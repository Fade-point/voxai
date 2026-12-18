#include <jni.h>

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <unistd.h>

namespace {

constexpr int kSlots = 2;
constexpr int kNotLinked = 2;

struct Slot {
    std::string system_hash;
    std::string image_hash;
    bool occupied = false;
    std::uint64_t stamp = 0;
};

std::mutex g_mu;
Slot g_slots[kSlots];
std::uint64_t g_tick = 0;
int g_threads = 4;
int g_context = 3072;
int g_memory_mb = 3584;

bool readable(const char* path) {
    return path != nullptr && path[0] != '\0' && access(path, R_OK) == 0;
}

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

std::string copy_string(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string copy(chars);
    env->ReleaseStringUTFChars(value, chars);
    return copy;
}

}  // namespace

extern "C" JNIEXPORT jintArray JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeProbe(JNIEnv* env, jobject) {
    const char* hexagon_paths[] = {
        "/vendor/lib64/libcdsprpc.so",
        "/vendor/lib64/libQnnHtp.so",
        "/vendor/lib64/libQnnHtpV73Stub.so",
        "/vendor/lib64/libQnnHtpV75Stub.so",
        "/vendor/lib64/libQnnHtpV79Stub.so",
        "/vendor/lib64/libhexagon_nn_skel.so",
    };
    const char* opencl_paths[] = {
        "/vendor/lib64/libOpenCL.so",
        "/system/vendor/lib64/libOpenCL.so",
        "/system/lib64/libOpenCL.so",
    };
    int hexagon = 0;
    for (const char* path : hexagon_paths) {
        if (readable(path)) {
            hexagon = 1;
            break;
        }
    }
    int opencl = 0;
    for (const char* path : opencl_paths) {
        if (readable(path)) {
            opencl = 1;
            break;
        }
    }
    jint values[3] = {0, hexagon, opencl};
    jintArray out = env->NewIntArray(3);
    if (out == nullptr) return nullptr;
    env->SetIntArrayRegion(out, 0, 3, values);
    return out;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeValidateGguf(JNIEnv* env, jobject, jstring path) {
    const std::string copy = copy_string(env, path);
    if (copy.empty()) return 1;
    return validate_gguf(copy.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeConfigure(
    JNIEnv*,
    jobject,
    jint threads,
    jint context,
    jint memory_mb) {
    std::lock_guard<std::mutex> lock(g_mu);
    g_threads = threads > 0 ? threads : 4;
    g_context = context > 0 ? context : 3072;
    g_memory_mb = memory_mb > 0 ? memory_mb : 3584;
    (void)g_threads;
    (void)g_context;
    (void)g_memory_mb;
    return kNotLinked;
}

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
        int hit = -1;
        for (int i = 0; i < kSlots; ++i) {
            if (g_slots[i].occupied && g_slots[i].system_hash == system && g_slots[i].image_hash == image) {
                hit = i;
                break;
            }
        }
        if (hit >= 0) {
            g_slots[hit].stamp = ++g_tick;
            slot = hit;
            warm = 1;
        } else {
            int empty = -1;
            for (int i = 0; i < kSlots; ++i) {
                if (!g_slots[i].occupied) {
                    empty = i;
                    break;
                }
            }
            int chosen = empty;
            if (chosen < 0) {
                chosen = 0;
                for (int i = 1; i < kSlots; ++i) {
                    if (g_slots[i].stamp < g_slots[chosen].stamp) chosen = i;
                }
            }
            g_slots[chosen].occupied = true;
            g_slots[chosen].system_hash = system;
            g_slots[chosen].image_hash = image;
            g_slots[chosen].stamp = ++g_tick;
            slot = chosen;
            warm = 0;
        }
    }
    jint values[2] = {slot, warm};
    jintArray out = env->NewIntArray(2);
    if (out == nullptr) return nullptr;
    env->SetIntArrayRegion(out, 0, 2, values);
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeResetCache(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mu);
    for (auto& slot : g_slots) {
        slot = Slot{};
    }
    g_tick = 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeStatus(JNIEnv*, jobject) {
    return kNotLinked;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_voxai_local_vision_NativeLlamaRuntime_nativeGenerate(JNIEnv*, jobject, jstring) {
    return nullptr;
}
