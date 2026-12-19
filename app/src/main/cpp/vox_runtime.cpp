/**
 * @file vox_runtime.cpp
 * @brief JNI bridge from NativeLlamaRuntime to llama.cpp and mtmd.
 *
 * One process-wide Engine is guarded by g_mu. Generation is greedy, stops at
 * the tool-call close tag or an end-of-generation token, and keeps two KV
 * sequences so a repeated screenshot re-evaluates only the new user turn.
 *
 * OpenCL is selected when a GPU device registers. The ICD loader is pointed at
 * the first readable vendor library under the vendor or system lib64 paths.
 * If the two-sequence context fails to allocate, the runtime falls back to one
 * CPU sequence. Hexagon is compiled out (VOX_HEXAGON_BUILT is 0).
 *
 * JNI strings and the RGB buffer are copied before generate() runs under the
 * lock. Callers must pass tightly packed RGB24, at most 64 MiB.
 * nativeRequestStop is lock-free. The sampler loop and the llama abort
 * callback both observe it.
 *
 * Error strings returned to Java start with "vox-error:" and are mapped in
 * VoxRuntime. They are status codes, not model text.
 */

#include <jni.h>

#include "llama.h"
#include "mtmd-helper.h"
#include "mtmd.h"

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <unistd.h>
#include <vector>

namespace {

/** KV sequences. A warm hit requires both hashes and a non-zero prefix end. */
constexpr int kSlots = 2;
constexpr int kBatch = 512;
constexpr int kMaxNew = 384;
constexpr int kTextHeadroom = 768;

/** One cached system-prompt plus screenshot prefix. */
struct Slot {
    std::string system_hash;
    std::string image_hash;
    llama_pos prefix_end = 0;
    bool occupied = false;
    std::uint64_t stamp = 0;
};

/**
 * Loaded model, context, vision projector, and greedy sampler.
 * Mutated only while g_mu is held, except the stop flag which is atomic.
 */
struct Engine {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    mtmd_context* vision = nullptr;
    llama_sampler* sampler = nullptr;
    std::string gguf;
    std::string mmproj;
    int threads = 4;
    int context = 3072;
    int memory_mb = 3584;
    int n_seq = 1;
    bool gpu = false;
    Slot slots[kSlots];
    std::uint64_t tick = 0;
};

/** Serializes load, unload, configure, cache reset, and generate. */
std::mutex g_mu;
Engine g;
std::once_flag g_backend_once;
/** Non-zero asks generate to return vox-error:stopped. Written without g_mu. */
std::atomic<int> g_stop{0};
int g_opencl_device = 0;
int g_hexagon_device = 0;

constexpr std::size_t kNativeErrorCap = 240;
std::mutex g_error_mu;
char g_last_native_error[kNativeErrorCap] = {};
char g_error_out[384] = {};

void remember_native_error(const char* text) {
    if (text == nullptr || text[0] == '\0') return;
    std::lock_guard<std::mutex> lock(g_error_mu);
    std::size_t n = 0;
    while (text[n] != '\0' && n + 1 < kNativeErrorCap) {
        const char ch = text[n];
        g_last_native_error[n] = (ch == '\n' || ch == '\r') ? ' ' : ch;
        ++n;
    }
    g_last_native_error[n] = '\0';
}

void capture_log(enum ggml_log_level level, const char* text, void*) {
    if (level == GGML_LOG_LEVEL_ERROR) remember_native_error(text);
}

const char* fail_load(const char* code) {
    std::lock_guard<std::mutex> lock(g_error_mu);
    if (g_last_native_error[0] == '\0') {
        std::snprintf(g_error_out, sizeof(g_error_out), "%s", code);
    } else {
        std::snprintf(g_error_out, sizeof(g_error_out), "%s | %s", code, g_last_native_error);
    }
    return g_error_out;
}

bool abort_requested(void*) {
    return g_stop.load(std::memory_order_relaxed) != 0;
}

bool readable(const char* path) {
    return path != nullptr && path[0] != '\0' && access(path, R_OK) == 0;
}

/**
 * Point the static ICD loader at a vendor OpenCL library when one is readable.
 * The shared object does not link that vendor library directly.
 */
void point_opencl_loader() {
    const char* paths[] = {
        "/vendor/lib64/libOpenCL.so",
        "/system/vendor/lib64/libOpenCL.so",
        "/system/lib64/libOpenCL.so",
    };
    for (const char* path : paths) {
        if (readable(path)) {
            setenv("OCL_ICD_FILENAMES", path, 1);
            return;
        }
    }
}

void scan_devices() {
    g_opencl_device = 0;
    g_hexagon_device = 0;
    const size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (dev == nullptr) continue;
        const char* name = ggml_backend_dev_name(dev);
        const char* desc = ggml_backend_dev_description(dev);
        std::string blob;
        if (name != nullptr) blob += name;
        blob.push_back(' ');
        if (desc != nullptr) blob += desc;
        for (char& ch : blob) {
            if (ch >= 'A' && ch <= 'Z') ch = static_cast<char>(ch - 'A' + 'a');
        }
        const auto type = ggml_backend_dev_type(dev);
        if (blob.find("hexagon") != std::string::npos || blob.find("htp") != std::string::npos) {
            g_hexagon_device = 1;
        }
        if (blob.find("opencl") != std::string::npos ||
            blob.find("adreno") != std::string::npos ||
            type == GGML_BACKEND_DEVICE_TYPE_GPU ||
            type == GGML_BACKEND_DEVICE_TYPE_IGPU) {
            if (blob.find("cpu") == std::string::npos || blob.find("opencl") != std::string::npos) {
                g_opencl_device = 1;
            }
        }
    }
}

/** Initialize llama and scan devices once. Vendor logs are discarded. */
void ensure_backend() {
    std::call_once(g_backend_once, [] {
        point_opencl_loader();
        llama_log_set(capture_log, nullptr);
        mtmd_log_set(capture_log, nullptr);
        mtmd_helper_log_set(capture_log, nullptr);
        llama_backend_init();
        scan_devices();
    });
}

std::string copy_string(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string copy(chars);
    env->ReleaseStringUTFChars(value, chars);
    return copy;
}

/**
 * Check the GGUF magic and a version in 1..6.
 * @return 0 ok, 1 unreadable, 2 bad header, 3 unsupported version.
 */
int validate_gguf(const char* path) {
    if (path == nullptr) return 1;
    FILE* file = std::fopen(path, "rb");
    if (file == nullptr) return 1;
    unsigned char header[8] = {};
    const std::size_t n = std::fread(header, 1, sizeof(header), file);
    std::fclose(file);
    if (n < sizeof(header)) return 2;
    if (header[0] != 'G' || header[1] != 'G' || header[2] != 'U' || header[3] != 'F') return 2;
    const std::uint32_t version = static_cast<std::uint32_t>(header[4]) |
        (static_cast<std::uint32_t>(header[5]) << 8) |
        (static_cast<std::uint32_t>(header[6]) << 16) |
        (static_cast<std::uint32_t>(header[7]) << 24);
    if (version < 1 || version > 6) return 3;
    return 0;
}

void clear_slots() {
    for (auto& slot : g.slots) slot = Slot{};
    g.tick = 0;
}

/** Free sampler, vision, context, then model. Clears both KV slots. */
void unload() {
    if (g.sampler != nullptr) {
        llama_sampler_free(g.sampler);
        g.sampler = nullptr;
    }
    if (g.vision != nullptr) {
        mtmd_free(g.vision);
        g.vision = nullptr;
    }
    if (g.ctx != nullptr) {
        llama_free(g.ctx);
        g.ctx = nullptr;
    }
    if (g.model != nullptr) {
        llama_model_free(g.model);
        g.model = nullptr;
    }
    g.n_seq = 1;
    clear_slots();
}

llama_context* make_context(llama_model* model, int context, int n_seq, int threads, bool gpu) {
    llama_context_params params = llama_context_default_params();
    params.n_ctx = static_cast<std::uint32_t>(context) * static_cast<std::uint32_t>(n_seq);
    params.n_batch = kBatch;
    params.n_ubatch = kBatch;
    params.n_seq_max = static_cast<std::uint32_t>(n_seq);
    params.n_threads = threads;
    params.n_threads_batch = threads;
    params.offload_kqv = gpu;
    params.op_offload = gpu;
    params.swa_full = n_seq > 1;
    params.kv_unified = false;
    params.no_perf = true;
    params.abort_callback = abort_requested;
    params.abort_callback_data = nullptr;
    return llama_init_from_model(model, params);
}

/**
 * Load weights and the mmproj.
 * Tries a 2-sequence GPU context first, then one CPU sequence.
 * @return nullptr on success, or a vox-error code the caller returns to Java.
 */
const char* load_model() {
    if (g.gguf.empty() || g.mmproj.empty()) return "vox-error:no-model";
    if (validate_gguf(g.gguf.c_str()) != 0 || validate_gguf(g.mmproj.c_str()) != 0) {
        return fail_load("vox-error:load:gguf");
    }
    ensure_backend();
    {
        std::lock_guard<std::mutex> lock(g_error_mu);
        g_last_native_error[0] = '\0';
    }
    const bool want_gpu = g_opencl_device == 1;
    try {
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = want_gpu ? -1 : 0;
        g.model = llama_model_load_from_file(g.gguf.c_str(), model_params);
        if (g.model == nullptr && want_gpu) {
            model_params.n_gpu_layers = 0;
            g.model = llama_model_load_from_file(g.gguf.c_str(), model_params);
        }
        if (g.model == nullptr) {
            unload();
            return fail_load("vox-error:load:gguf");
        }
        bool gpu = model_params.n_gpu_layers != 0;

        g.ctx = nullptr;
        try {
            g.ctx = make_context(g.model, g.context, 2, g.threads, gpu);
            g.n_seq = 2;
        } catch (...) {
            g.ctx = nullptr;
        }
        if (g.ctx == nullptr && gpu) {
            llama_model_free(g.model);
            g.model = nullptr;
            model_params.n_gpu_layers = 0;
            g.model = llama_model_load_from_file(g.gguf.c_str(), model_params);
            if (g.model == nullptr) {
                unload();
                return fail_load("vox-error:load:gguf");
            }
            gpu = false;
            g.ctx = make_context(g.model, g.context, 1, g.threads, false);
            g.n_seq = 1;
        } else if (g.ctx == nullptr) {
            g.ctx = make_context(g.model, g.context, 1, g.threads, false);
            g.n_seq = 1;
        }
        g.gpu = gpu && g.ctx != nullptr && g.n_seq == 2;
        if (g.ctx == nullptr) {
            unload();
            return fail_load("vox-error:load:ctx");
        }
        llama_set_abort_callback(g.ctx, abort_requested, nullptr);

        mtmd_context_params vision_params = mtmd_context_params_default();
        vision_params.use_gpu = g.gpu;
        vision_params.print_timings = false;
        vision_params.n_threads = g.threads;
        vision_params.warmup = false;
        vision_params.image_max_tokens = g.context > kTextHeadroom ? g.context - kTextHeadroom : 256;
        vision_params.media_marker = mtmd_default_marker();
        g.vision = mtmd_init_from_file(g.mmproj.c_str(), g.model, vision_params);
        if (g.vision == nullptr && vision_params.use_gpu) {
            vision_params.use_gpu = false;
            g.vision = mtmd_init_from_file(g.mmproj.c_str(), g.model, vision_params);
        }
        if (g.vision == nullptr) {
            unload();
            return fail_load("vox-error:load:mmproj");
        }

        llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
        sampler_params.no_perf = true;
        g.sampler = llama_sampler_chain_init(sampler_params);
        if (g.sampler == nullptr) {
            unload();
            return fail_load("vox-error:load:sampler");
        }
        llama_sampler_chain_add(g.sampler, llama_sampler_init_greedy());
        clear_slots();
        return nullptr;
    } catch (...) {
        unload();
        return fail_load("vox-error:load:ctx");
    }
}

const char* ensure_loaded() {
    const bool same = g.model != nullptr && g.ctx != nullptr && g.vision != nullptr && g.sampler != nullptr;
    if (same) return nullptr;
    unload();
    return load_model();
}

std::string without_marker(std::string text, const std::string& marker) {
    if (marker.empty()) return text;
    std::size_t at = 0;
    while ((at = text.find(marker, at)) != std::string::npos) {
        text.replace(at, marker.size(), " ");
    }
    return text;
}

int eval_chunks(
    const std::string& text,
    bool add_special,
    mtmd_bitmap* bitmap,
    llama_pos n_past,
    llama_seq_id seq,
    bool logits_last,
    llama_pos* out_pos) {
    mtmd_input_chunks* chunks = mtmd_input_chunks_init();
    if (chunks == nullptr) return -1;
    mtmd_input_text input;
    input.text = text.c_str();
    input.text_len = text.size();
    input.add_special = add_special;
    input.parse_special = true;
    const mtmd_bitmap* bitmaps[1] = {bitmap};
    const int rc_tok = mtmd_tokenize(
        g.vision,
        chunks,
        &input,
        bitmap != nullptr ? bitmaps : nullptr,
        bitmap != nullptr ? 1 : 0);
    if (rc_tok != 0) {
        mtmd_input_chunks_free(chunks);
        return rc_tok;
    }
    const int rc = mtmd_helper_eval_chunks(
        g.vision,
        g.ctx,
        chunks,
        n_past,
        seq,
        kBatch,
        logits_last,
        out_pos);
    mtmd_input_chunks_free(chunks);
    return rc;
}

/**
 * Greedy decode. Stops on end-of-generation, the tool-call close tag,
 * 6000 characters, kMaxNew tokens, or the stop flag.
 */
std::string sample_tokens(llama_pos pos, llama_seq_id seq) {
    const llama_vocab* vocab = llama_model_get_vocab(g.model);
    llama_sampler_reset(g.sampler);
    llama_batch_ext* batch = llama_batch_ext_init(g.ctx);
    if (batch == nullptr) return "vox-error:decode";
    std::string out;
    out.reserve(512);
    for (int i = 0; i < kMaxNew; ++i) {
        if (g_stop.load(std::memory_order_relaxed) != 0) {
            llama_batch_ext_free(batch);
            return "vox-error:stopped";
        }
        const llama_token id = llama_sampler_sample(g.sampler, g.ctx, -1);
        llama_sampler_accept(g.sampler, id);
        if (llama_vocab_is_eog(vocab, id)) break;
        char piece[256];
        const int n = llama_token_to_piece(vocab, id, piece, static_cast<int32_t>(sizeof(piece)), 0, true);
        if (n > 0) out.append(piece, piece + n);
        if (out.find("</tool_call>") != std::string::npos || out.size() > 6000) break;
        llama_batch_ext_clear(batch);
        const int32_t idx = llama_batch_ext_add_token(batch, seq, id);
        if (idx < 0) {
            llama_batch_ext_free(batch);
            return out.empty() ? "vox-error:decode" : out;
        }
        llama_batch_ext_set_pos(batch, idx, &pos);
        llama_batch_ext_set_output_logits(batch, idx, true);
        if (llama_process(g.ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            llama_batch_ext_free(batch);
            return out.empty() ? "vox-error:decode" : out;
        }
        pos += 1;
    }
    llama_batch_ext_free(batch);
    return out;
}

/**
 * Choose a KV sequence. Warm when the hashes match an occupied slot.
 * Otherwise the first empty slot, or the oldest stamp. Does not write the slot.
 */
int pick_slot(const std::string& system_hash, const std::string& image_hash, bool* warm) {
    const int limit = g.n_seq >= 2 ? kSlots : 1;
    int hit = -1;
    for (int i = 0; i < limit; ++i) {
        if (g.slots[i].occupied && g.slots[i].system_hash == system_hash && g.slots[i].image_hash == image_hash &&
            g.slots[i].prefix_end > 0) {
            hit = i;
            break;
        }
    }
    if (hit >= 0) {
        g.slots[hit].stamp = ++g.tick;
        *warm = true;
        return hit;
    }
    int chosen = -1;
    for (int i = 0; i < limit; ++i) {
        if (!g.slots[i].occupied) {
            chosen = i;
            break;
        }
    }
    if (chosen < 0) {
        chosen = 0;
        for (int i = 1; i < limit; ++i) {
            if (g.slots[i].stamp < g.slots[chosen].stamp) chosen = i;
        }
    }
    *warm = false;
    return chosen;
}

/**
 * Evaluate the screenshot prefix when cold, then the user turn.
 * A warm slot drops tokens after prefix_end and does not re-read the image.
 * The user string has the media marker removed so it cannot add another image.
 */
std::string generate(
    const std::string& system,
    const std::string& user,
    const std::string& system_hash,
    const std::string& image_hash,
    const std::vector<unsigned char>& rgb,
    int width,
    int height) {
    if (const char* error = ensure_loaded()) return error;
    if (g_stop.load(std::memory_order_relaxed) != 0) return "vox-error:stopped";
    if (width <= 0 || height <= 0 || rgb.size() != static_cast<std::size_t>(width) * static_cast<std::size_t>(height) * 3) {
        return "vox-error:image";
    }

    const std::string marker = mtmd_default_marker();
    std::string prefix = system;
    if (prefix.find(marker) == std::string::npos) {
        prefix.push_back('\n');
        prefix += marker;
        prefix.push_back('\n');
    }
    const std::string user_text = without_marker(user, marker);
    bool warm = false;
    const int slot_index = pick_slot(system_hash, image_hash, &warm);
    Slot& slot = g.slots[slot_index];
    const llama_seq_id seq = slot_index;
    llama_memory_t memory = llama_get_memory(g.ctx);

    if (warm) {
        if (!llama_memory_seq_rm(memory, seq, slot.prefix_end, -1)) warm = false;
    }
    if (!warm) {
        llama_memory_seq_rm(memory, seq, 0, -1);
        mtmd_bitmap* bitmap = mtmd_bitmap_init(
            static_cast<std::uint32_t>(width),
            static_cast<std::uint32_t>(height),
            rgb.data());
        if (bitmap == nullptr) return "vox-error:image";
        mtmd_bitmap_set_id(bitmap, image_hash.c_str());
        llama_pos prefix_end = 0;
        const int rc = eval_chunks(prefix, true, bitmap, 0, seq, false, &prefix_end);
        mtmd_bitmap_free(bitmap);
        if (g_stop.load(std::memory_order_relaxed) != 0) return "vox-error:stopped";
        if (rc != 0 || prefix_end <= 0) {
            slot = Slot{};
            return "vox-error:context";
        }
        slot.occupied = true;
        slot.system_hash = system_hash;
        slot.image_hash = image_hash;
        slot.prefix_end = prefix_end;
        slot.stamp = ++g.tick;
    }

    llama_pos past = 0;
    const int rc_user = eval_chunks(user_text, false, nullptr, slot.prefix_end, seq, true, &past);
    if (g_stop.load(std::memory_order_relaxed) != 0) return "vox-error:stopped";
    if (rc_user != 0) return "vox-error:context";
    return sample_tokens(past, seq);
}

jstring result_string(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}

}  // namespace

/**
 * Probe linked backends.
 * Returns three ints: llama linked (always 1 in this file), Hexagon device
 * (forced to 0 because VOX_HEXAGON_BUILT is 0), OpenCL device.
 * Backend init runs once. Device flags are read without g_mu after that.
 */
extern "C" JNIEXPORT jintArray JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeProbe(JNIEnv* env, jobject) {
    ensure_backend();
    int hexagon = 0;
#if VOX_HEXAGON_BUILT
    hexagon = g_hexagon_device;
#else
    (void)g_hexagon_device;
    hexagon = 0;
#endif
    const int opencl = g_opencl_device;
    jint values[3] = {1, hexagon, opencl};
    jintArray out = env->NewIntArray(3);
    if (out == nullptr) return nullptr;
    env->SetIntArrayRegion(out, 0, 3, values);
    return out;
}

/** Copy the path, then return the validate_gguf code. Empty path is 1. */
extern "C" JNIEXPORT jint JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeValidateGguf(JNIEnv* env, jobject, jstring path) {
    const std::string copy = copy_string(env, path);
    if (copy.empty()) return 1;
    return validate_gguf(copy.c_str());
}

/**
 * Store the resource plan. Reloads the model when threads or context change
 * under an already loaded engine. Non-positive inputs fall back to 4 / 3072 / 3584.
 * Holds g_mu.
 */
extern "C" JNIEXPORT jint JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeConfigure(
    JNIEnv*,
    jobject,
    jint threads,
    jint context,
    jint memory_mb) {
    std::lock_guard<std::mutex> lock(g_mu);
    const int next_threads = threads > 0 ? threads : 4;
    const int next_context = context > 256 ? context : 3072;
    const int next_memory = memory_mb > 0 ? memory_mb : 3584;
    if (g.model != nullptr && (next_threads != g.threads || next_context != g.context)) {
        unload();
    }
    g.threads = next_threads;
    g.context = next_context;
    g.memory_mb = next_memory;
    return 0;
}

/**
 * Peek at pick_slot. Returns {slot, warm}. Does not fill a cold slot.
 * Generate owns the live cache. Holds g_mu only around the pick.
 */
extern "C" JNIEXPORT jintArray JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeCacheResolve(
    JNIEnv* env,
    jobject,
    jstring system_hash,
    jstring image_hash) {
    const std::string system = copy_string(env, system_hash);
    const std::string image = copy_string(env, image_hash);
    int slot = 0;
    int warm = 0;
    {
        std::lock_guard<std::mutex> lock(g_mu);
        bool is_warm = false;
        slot = pick_slot(system, image, &is_warm);
        warm = is_warm ? 1 : 0;
    }
    jint values[2] = {slot, warm};
    jintArray out = env->NewIntArray(2);
    if (out == nullptr) return nullptr;
    env->SetIntArrayRegion(out, 0, 2, values);
    return out;
}

/** Clear llama KV memory and both slot records. Holds g_mu. */
extern "C" JNIEXPORT void JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeResetCache(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mu);
    if (g.ctx != nullptr) {
        llama_memory_clear(llama_get_memory(g.ctx), true);
    }
    clear_slots();
}

/** Reserved status. Always 0. Java treats 0 plus a probe value of 1 as linked. */
extern "C" JNIEXPORT jint JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeStatus(JNIEnv*, jobject) {
    return 0;
}

/**
 * Replace model paths. A change unloads the engine so the next generate
 * cannot keep using the previous weights. Holds g_mu.
 */
extern "C" JNIEXPORT void JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeSetModels(JNIEnv* env, jobject, jstring gguf, jstring mmproj) {
    const std::string weights = copy_string(env, gguf);
    const std::string projector = copy_string(env, mmproj);
    std::lock_guard<std::mutex> lock(g_mu);
    if (weights != g.gguf || projector != g.mmproj) {
        unload();
        g.gguf = weights;
        g.mmproj = projector;
    }
}

/** Set the stop flag. Does not take g_mu, so it can interrupt generate. */
extern "C" JNIEXPORT void JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeRequestStop(JNIEnv*, jobject) {
    g_stop.store(1, std::memory_order_relaxed);
}

/** Clear the stop flag before a new command. Does not take g_mu. */
extern "C" JNIEXPORT void JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeClearStop(JNIEnv*, jobject) {
    g_stop.store(0, std::memory_order_relaxed);
}

/**
 * Copy the RGB buffer and the strings, then generate under g_mu.
 * Rejects a null buffer, a non-positive size, a length other than width*height*3,
 * and anything over 64 MiB. Exceptions become vox-error:decode.
 */
extern "C" JNIEXPORT jstring JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeGenerate(
    JNIEnv* env,
    jobject,
    jstring system,
    jstring user,
    jstring system_hash,
    jstring image_hash,
    jbyteArray rgb,
    jint width,
    jint height) {
    if (rgb == nullptr || width <= 0 || height <= 0) return result_string(env, "vox-error:image");
    const jsize length = env->GetArrayLength(rgb);
    const std::int64_t need = static_cast<std::int64_t>(width) * static_cast<std::int64_t>(height) * 3;
    if (need <= 0 || need != static_cast<std::int64_t>(length) || need > 64 * 1024 * 1024) {
        return result_string(env, "vox-error:image");
    }
    std::vector<unsigned char> pixels(static_cast<std::size_t>(length));
    env->GetByteArrayRegion(rgb, 0, length, reinterpret_cast<jbyte*>(pixels.data()));
    if (env->ExceptionCheck()) return nullptr;
    const std::string system_copy = copy_string(env, system);
    const std::string user_copy = copy_string(env, user);
    const std::string system_key = copy_string(env, system_hash);
    const std::string image_key = copy_string(env, image_hash);
    std::string output;
    {
        std::lock_guard<std::mutex> lock(g_mu);
        try {
            output = generate(system_copy, user_copy, system_key, image_key, pixels, width, height);
        } catch (...) {
            output = "vox-error:decode";
        }
    }
    return result_string(env, output);
}
