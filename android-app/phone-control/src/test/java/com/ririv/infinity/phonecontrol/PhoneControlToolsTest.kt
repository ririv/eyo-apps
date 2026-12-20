package com.ririv.infinity.phonecontrol

import com.ririv.infinity.LocalAdbViewModel.PrivilegedSource as Source
import com.ririv.infinity.accessibility.PhoneAccessibilityService.Availability
import com.ririv.infinity.localadb.AdbCapabilityState
import com.ririv.infinity.localadb.AdbRecoveryState
import com.ririv.infinity.androidprivilege.PrivilegeIdentity
import com.ririv.infinity.androidprivilege.PrivilegeSource
import com.ririv.infinity.androidprivilege.PrivilegeStatus
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhoneControlToolsTest {
    @Test
    fun androidRegistersAllThreeAddressesAndAnswersStatusDirectly() = runTest {
        val tools = PhoneControlTools(FakeControl()) { _, _ -> error("状态查询不应出现审批") }
        val namespace = tools.dynamicTools().getJSONObject(0)
        assertEquals("phone_control", namespace.getString("name"))
        val specs = namespace.getJSONArray("tools")
        assertEquals(listOf("status", "select", "pair_adb"), List(specs.length()) { specs.getJSONObject(it).getString("name") })
        assertEquals("authorizationRequired", report(tools.execute(status())).state("androidShell"))
    }

    @Test
    fun adbDoesNotChangeSettingsBeforeConfirmation() = runTest {
        val control = FakeControl()
        val approval = PhoneControlApproval {}
        val tools = PhoneControlTools(control, approval::request)
        val result = async(start = CoroutineStart.UNDISPATCHED) { tools.execute(select("adb")) }
        val request = approval.read("thread")!!
        assertEquals("adb", request.getJSONObject("request").getString("type"))
        assertTrue(control.calls.isEmpty())
        assertFalse(approval.decide("other", request.getString("requestId"), PhoneControlDecision.ACCEPT))
        assertTrue(approval.decide("thread", request.getString("requestId"), PhoneControlDecision.ACCEPT))
        assertFalse(approval.decide("thread", request.getString("requestId"), PhoneControlDecision.ACCEPT))
        assertTrue(result.await().getBoolean("success"))
        assertEquals(listOf("source:ADB", "authorized:true"), control.calls)
        assertNull(approval.read("thread"))
    }

    @Test
    fun endingTheIssuingTurnDismissesTheRequestWithoutGrantingAccess() = runTest {
        val control = FakeControl()
        val approval = PhoneControlApproval {}
        val tools = PhoneControlTools(control, approval::request)
        val result = async(start = CoroutineStart.UNDISPATCHED) { runCatching { tools.execute(select("adb")) } }
        approval.observe(JSONObject("""{"method":"turn/completed","params":{"threadId":"thread","turn":{"id":"other"}}}"""))
        assertNotNull(approval.read("thread"))
        approval.observe(JSONObject("""{"method":"turn/completed","params":{"threadId":"thread","turn":{"id":"turn"}}}"""))
        assertTrue(result.await().isFailure)
        assertTrue(control.calls.isEmpty())
        assertNull(approval.read("thread"))
    }

    @Test
    fun shizukuUsesTheIdentityShownToTheUser() = runTest {
        val control = FakeControl().apply {
            privilege = PrivilegeStatus.PermissionRequired(PrivilegeSource.SUI, PrivilegeIdentity.ROOT)
        }
        val tools = PhoneControlTools(control) { _, prompt ->
            assertEquals(PhoneControlPrompt.Shizuku(PrivilegeSource.SUI, PrivilegeIdentity.ROOT), prompt)
            PhoneControlDecision.ACCEPT
        }
        val result = tools.execute(select("shizuku"))
        assertEquals(listOf("source:SHIZUKU", "connect:ROOT", "authorized:true"), control.calls)
        assertEquals("ready", report(result).state("androidShell"))
        assertEquals("sui", report(result).getJSONObject("androidShell").getString("source"))
    }

    @Test
    fun changedPrivilegeIdentityDoesNotReuseEarlierApproval() = runTest {
        val control = FakeControl()
        val tools = PhoneControlTools(control) { _, _ ->
            control.privilege = PrivilegeStatus.PermissionRequired(PrivilegeSource.SHIZUKU, PrivilegeIdentity.ROOT)
            PhoneControlDecision.ACCEPT
        }
        val result = runCatching { tools.execute(select("shizuku")) }
        assertTrue(result.isFailure)
        assertTrue(control.calls.isEmpty())
    }

    @Test
    fun pairingDoesNotReturnTheCodeAndDisablingNeedsNoConfirmation() = runTest {
        val control = FakeControl().apply { source = Source.ADB }
        val tools = PhoneControlTools(control) { _, _ -> error("不应出现审批") }
        val result = tools.execute(call("pair_adb", "code", "456789"))
        assertEquals("authorizationRequired", report(result).state("androidShell"))
        assertFalse(result.toString().contains("456789"))
        tools.execute(select("disabled"))
        assertEquals(listOf("pair", "source:DISABLED"), control.calls)
    }

    @Test
    fun accessibilityMakesPrimaryScreenReadyWithoutShell() = runTest {
        val control = FakeControl().apply {
            accessibilityEnabled = true
            accessibilityConnected = true
            authorized = true
        }
        val tools = PhoneControlTools(control) { _, _ -> error("不应出现审批") }
        val status = call("status", "", "").put("arguments", JSONObject())
        val report = report(tools.execute(status))
        assertEquals("ready", report.state("primaryScreen"))
        assertEquals("disabled", report.state("androidShell"))
        assertTrue(runCatching { tools.execute(select("accessibility")) }.isFailure)
        assertTrue(control.calls.isEmpty())
        control.authorized = false
        assertEquals("authorizationRequired", report(tools.execute(status)).state("primaryScreen"))
    }

    @Test
    fun accessibilityAndAdbAreReportedIndependentlyWithoutSilentFallback() = runTest {
        val control = FakeControl().apply {
            authorized = true
            source = Source.ADB
            adbConnected = true
            accessibilityEnabled = true
        }
        val tools = PhoneControlTools(control) { _, _ -> error("不应出现审批") }
        val status = call("status", "", "").put("arguments", JSONObject())
        val waiting = report(tools.execute(status))
        assertEquals("ready", waiting.state("androidShell"))
        assertEquals("permissionRequired", waiting.state("primaryScreen"))

        control.accessibilityConnected = true
        val combined = report(tools.execute(status))
        assertEquals("ready", combined.state("androidShell"))
        assertEquals("ready", combined.state("primaryScreen"))

        val disabled = report(tools.execute(select("disabled")))
        assertTrue(disabled.getBoolean("accessibilityEnabled"))
        assertEquals("ready", disabled.state("primaryScreen"))
        assertEquals("disabled", disabled.state("androidShell"))
    }

    @Test
    fun lockAndPowerAreIndependentOfShellAndSecondaryDisplay() = runTest {
        val control = FakeControl().apply {
            authorized = true
            source = Source.ADB
            adbConnected = true
            accessibilityEnabled = true
            accessibilityConnected = true
            device = PhoneDeviceState(true, ScreenPower.OFF, SecondaryDisplay.OPEN)
        }
        val tools = PhoneControlTools(control) { _, _ -> error("状态查询不应出现审批") }
        val locked = report(tools.execute(status()))
        assertEquals("locked", locked.state("primaryScreen"))
        assertEquals("off", locked.getJSONObject("primaryScreen").getString("power"))
        assertEquals("locked", locked.getJSONObject("secondaryDisplay").getString("uiTree"))
        assertEquals("open", locked.state("secondaryDisplay"))
        assertEquals("ready", locked.state("androidShell"))

        control.device = control.device.copy(locked = false)
        val dark = report(tools.execute(status()))
        assertEquals("screenOff", dark.state("primaryScreen"))
        assertEquals("screenOff", dark.getJSONObject("primaryScreen").getString("uiTree"))
        assertEquals("ready", dark.getJSONObject("secondaryDisplay").getString("uiTree"))
        control.device = control.device.copy(power = ScreenPower.ON)
        val awake = report(tools.execute(status()))
        assertEquals("ready", awake.state("primaryScreen"))
        assertEquals("accessibility", awake.getJSONObject("primaryScreen").getString("source"))
        assertTrue(control.calls.isEmpty())
    }

    @Test
    fun adbAloneDoesNotGrantUiTreeOrImplicitlyOpenADisplay() = runTest {
        val control = FakeControl().apply {
            authorized = true
            source = Source.ADB
            adbConnected = true
        }
        val tools = PhoneControlTools(control) { _, _ -> error("状态查询不应出现审批") }
        val report = report(tools.execute(status()))
        assertEquals("ready", report.state("primaryScreen"))
        assertEquals("adb", report.getJSONObject("primaryScreen").getString("source"))
        assertEquals("disabled", report.getJSONObject("primaryScreen").getString("uiTree"))
        assertEquals("available", report.state("secondaryDisplay"))
        assertEquals("notOpen", report.getJSONObject("secondaryDisplay").getString("uiTree"))
        control.device = control.device.copy(secondary = SecondaryDisplay.WINDOW_REQUIRED)
        assertEquals("windowRequired", report(tools.execute(status())).state("secondaryDisplay"))
        control.device = control.device.copy(secondary = SecondaryDisplay.UNBOUND)
        assertEquals("connecting", report(tools.execute(status())).state("secondaryDisplay"))
        control.adbConnected = false
        assertEquals("disconnected", report(tools.execute(status())).state("androidShell"))
        assertTrue(control.calls.isEmpty())
    }

    private fun JSONObject.state(key: String) = getJSONObject(key).getString("status")
    private fun status() = call("status", "", "").put("arguments", JSONObject())
    private fun select(source: String) = call("select", "source", source)

    private fun call(tool: String, key: String, value: String) = JSONObject()
        .put("namespace", PhoneControlTools.NAMESPACE).put("tool", tool)
        .put("threadId", "thread").put("turnId", "turn")
        .put("arguments", JSONObject().put(key, value))

    private fun report(result: JSONObject) =
        JSONObject(result.getJSONArray("contentItems").getJSONObject(0).getString("text"))

    private class FakeControl : PhoneControlAccess {
        var source = Source.DISABLED
        var authorized = false
        var accessibilityEnabled = false
        var accessibilityConnected = false
        var adbConnected = false
        var privilege: PrivilegeStatus =
            PrivilegeStatus.PermissionRequired(PrivilegeSource.SHIZUKU, PrivilegeIdentity.SHELL)
        val calls = mutableListOf<String>()

        override fun snapshot() = PhoneControlSnapshot(source, authorized, true, privilege)
        var device = PhoneDeviceState(false, ScreenPower.ON, SecondaryDisplay.CLOSED)
        override fun deviceState(threadId: String): PhoneDeviceState {
            assertEquals("thread", threadId)
            return device
        }
        override fun channels() = PhoneChannels(snapshot(), accessibilityEnabled,
            if (accessibilityConnected) Availability.CONNECTED else Availability.PERMISSION_REQUIRED,
            if (source != Source.ADB) AdbCapabilityState.Disabled else AdbCapabilityState.Enabled(
                if (adbConnected) AdbRecoveryState.Connected(5555) else AdbRecoveryState.Disconnected))
        override suspend fun selectPrivilegedSource(source: Source) {
            calls += "source:$source"
            this.source = source
        }
        override suspend fun authorize(authorized: Boolean) {
            calls += "authorized:$authorized"
            this.authorized = authorized
        }
        override suspend fun pairAdb(code: String) {
            assertEquals("456789", code)
            calls += "pair"
        }
        override suspend fun connectShizuku(identity: PrivilegeIdentity) {
            calls += "connect:$identity"
            privilege = PrivilegeStatus.Connected(PrivilegeSource.SUI, identity)
        }
    }
}
