package com.voxai.local.core

import com.voxai.local.core.command.AdjustDirection
import com.voxai.local.core.command.Layer
import com.voxai.local.core.command.MediaControl
import com.voxai.local.core.command.ParsedCommand
import com.voxai.local.core.command.ScrollDirection
import com.voxai.local.core.command.SettingsPanel
import com.voxai.local.core.planner.CommandPlanner
import com.voxai.local.core.planner.Plan
import com.voxai.local.core.planner.PlannerInput
import com.voxai.local.core.router.CommandRouter
import com.voxai.local.core.safety.ActionRisk
import com.voxai.local.core.safety.KillSwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterPlannerTest {
    private val router = CommandRouter()
    private val planner = CommandPlanner()

    @Test
    fun fastPathCommands() {
        assertEquals(ParsedCommand.Back, router.route("go back!").command)
        assertEquals(Layer.FAST_PATH, router.route("go back").layer)
        assertEquals(ParsedCommand.Home, router.route("navigate to home").command)
        assertEquals(ParsedCommand.Recents, router.route("recent apps").command)
        assertEquals(ParsedCommand.Notifications, router.route("open notifications").command)
        assertEquals(ParsedCommand.QuickSettings, router.route("quick settings").command)
        assertEquals(ParsedCommand.Scroll(ScrollDirection.DOWN), router.route("scroll down").command)
        assertEquals(ParsedCommand.Scroll(ScrollDirection.UP), router.route("swipe up a little").command)
        assertEquals(ParsedCommand.Media(MediaControl.NEXT), router.route("next track").command)
        assertEquals(ParsedCommand.Advance(true), router.route("next").command)
        assertEquals(Layer.UI_TREE, router.route("previous").layer)
        assertEquals(ParsedCommand.OpenSettings(SettingsPanel.DISPLAY), router.route("open Display").command)
        assertEquals(ParsedCommand.OpenSettings(SettingsPanel.CONNECTIONS), router.route("open connections").command)
        assertEquals(ParsedCommand.OpenSettings(SettingsPanel.MAIN), router.route("open settings").command)
        assertEquals(ParsedCommand.OpenSettings(SettingsPanel.WIFI), router.route("open wifi").command)
        assertEquals(ParsedCommand.OpenClock(false), router.route("open Clock").command)
        assertEquals(ParsedCommand.OpenClock(true), router.route("open world clock").command)
        assertEquals(ParsedCommand.Volume(AdjustDirection.UP), router.route("volume up").command)
        assertEquals(ParsedCommand.Volume(AdjustDirection.MUTE), router.route("mute").command)
        assertEquals(ParsedCommand.Brightness(AdjustDirection.DOWN), router.route("brightness down").command)
        val maps = router.route("search Google Maps for Coffee Shops")
        assertEquals(ParsedCommand.MapsSearch("Coffee Shops"), maps.command)
        assertEquals(Layer.FAST_PATH, maps.layer)
        val app = router.route("open Chrome")
        assertEquals(ParsedCommand.OpenApp("Chrome"), app.command)
        assertEquals(Layer.FAST_PATH, app.layer)
    }

    @Test
    fun treeAndVisionRoutes() {
        val tap = router.route("tap the Search button")
        assertEquals(ParsedCommand.TapLabel("Search button"), tap.command)
        assertEquals(Layer.UI_TREE, tap.layer)
        assertTrue(tap.visionFallback)
        val where = router.route("where is the mic?")
        assertEquals(ParsedCommand.WhereIs("mic"), where.command)
        assertTrue(where.visionFallback)
        assertEquals(ParsedCommand.ReadScreen, router.route("what's on my screen").command)
        assertFalse(router.route("what's on my screen").visionFallback)
        val typed = router.route("type \"Hello\"")
        assertEquals(ParsedCommand.TypeText("Hello"), typed.command)
        assertEquals(Layer.UI_TREE, typed.layer)
        val ask = router.route("what is this page?")
        assertTrue(ask.command is ParsedCommand.AskScreen)
        assertEquals(Layer.VISION, ask.layer)
        assertEquals(Layer.VISION, router.route("show the hidden menu").layer)
        assertEquals(Layer.FAST_PATH, router.route("hello there").layer)
    }

    @Test
    fun plannerBlocksPaymentsAndConfirmsWrites() {
        val send = planner.plan(PlannerInput("tap Send", confirmationArmed = false))
        assertTrue(send is Plan.Run)
        assertEquals(ActionRisk.CONFIRM, (send as Plan.Run).risk)
        val pay = planner.plan(PlannerInput("tap Pay now", confirmationArmed = false))
        assertTrue(pay is Plan.Reject)
        val wallet = planner.plan(PlannerInput("open Samsung Wallet", confirmationArmed = false))
        assertTrue(wallet is Plan.Reject)
        val playback = planner.plan(PlannerInput("tap playback", confirmationArmed = false))
        assertTrue(playback is Plan.Run)
        assertEquals(ActionRisk.ALLOW, (playback as Plan.Run).risk)
        val password = planner.plan(PlannerInput("type my password", confirmationArmed = false))
        assertTrue(password is Plan.Reject)
        val chrome = planner.plan(PlannerInput("open Chrome", confirmationArmed = false))
        assertTrue(chrome is Plan.Run)
        assertEquals(ActionRisk.ALLOW, (chrome as Plan.Run).risk)
    }

    @Test
    fun plannerHonorsKillSwitchAndCountdown() {
        assertTrue(KillSwitch.isAbort("Stop!"))
        assertTrue(KillSwitch.isGo("go ahead"))
        assertFalse(KillSwitch.isGo("confirm payment"))
        assertTrue(planner.plan(PlannerInput("stop", confirmationArmed = true)) is Plan.Abort)
        assertTrue(planner.plan(PlannerInput("go", confirmationArmed = true)) is Plan.ConfirmNow)
        assertTrue(planner.plan(PlannerInput("go", confirmationArmed = false)) is Plan.Run)
        val replaced = planner.plan(PlannerInput("go home", confirmationArmed = true))
        assertTrue(replaced is Plan.Run)
        assertEquals(ParsedCommand.Home, (replaced as Plan.Run).route.command)
        assertTrue(replaced.cancelledPending)
        val tooLong = planner.plan(PlannerInput("a".repeat(501), confirmationArmed = false))
        assertTrue(tooLong is Plan.Reject)
    }
}
