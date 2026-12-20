package com.ririv.infinity.localadb

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalAdbRecoveryTest {
    private class Store(override var mode: AdbCapabilityMode = AdbCapabilityMode.ENABLED) : AdbCapabilityStore
    private class Connection : RecoverableAdbConnection {
        var port: Int? = null
        var paired = 0
        val attempts = mutableListOf<Int>()
        val pairingPorts = mutableListOf<Int>()
        var error: Exception? = null
        override fun connectedPort() = port
        override suspend fun pair(port: Int, code: String) { paired++; pairingPorts += port }
        override suspend fun connect(port: Int) { attempts += port; error?.let { throw it }; this.port = port }
        override fun disconnect() { port = null }
    }

    @Test fun restoresSavedAuthorizationWithoutPairing() = runTest {
        val connection = Connection()
        val recovery = LocalAdbRecovery(backgroundScope, connection, { 37002 }, { 37001 }, Store())
        recovery.onForeground(); runCurrent()
        assertEquals(AdbCapabilityState.Enabled(AdbRecoveryState.Connected(37002)), recovery.state.value)
        assertEquals(0, connection.paired)
        recovery.onBackground(); recovery.onForeground(); runCurrent()
        assertEquals(listOf(37002), connection.attempts)
    }

    @Test fun pairingEnabledCapabilityConnectsAutomatically() = runTest {
        val connection = Connection()
        val store = Store(AdbCapabilityMode.DISABLED)
        val recovery = LocalAdbRecovery(backgroundScope, connection, { 37002 }, { 38001 }, store)
        recovery.onForeground(); runCurrent()
        assertTrue(connection.attempts.isEmpty())
        recovery.setMode(AdbCapabilityMode.ENABLED)
        recovery.pair("123456"); runCurrent()
        assertEquals(AdbCapabilityMode.ENABLED, store.mode)
        assertEquals(1, connection.paired)
        assertEquals(listOf(38001), connection.pairingPorts)
        assertEquals(listOf(37002), connection.attempts)
    }

    @Test fun rediscoversChangedPortAfterConnectionLoss() = runTest {
        val connection = Connection()
        var port = 37002
        val recovery = LocalAdbRecovery(backgroundScope, connection, { port }, { 37001 }, Store())
        recovery.onForeground(); runCurrent()
        connection.port = null; port = 38002
        advanceTimeBy(3001); runCurrent()
        assertEquals(listOf(37002, 38002), connection.attempts)
        assertEquals(0, connection.paired)
    }

    @Test fun disabledCapabilityStaysDisabledAcrossRestartsAndRejectsExecution() = runTest {
        val store = Store()
        val connection = Connection()
        val recovery = LocalAdbRecovery(backgroundScope, connection, { 37002 }, { 37001 }, store)
        recovery.onForeground(); runCurrent(); recovery.setMode(AdbCapabilityMode.DISABLED)
        recovery.onBackground(); recovery.onForeground(); runCurrent()
        val next = LocalAdbRecovery(backgroundScope, connection, { error("不应发现") }, { error("不应配对") }, store)
        next.onForeground(); runCurrent()
        assertEquals(AdbCapabilityMode.DISABLED, store.mode)
        assertEquals(AdbCapabilityState.Disabled, next.state.value)
        assertThrows(IllegalStateException::class.java) { next.requireEnabled() }
        assertNull(connection.port)
        assertEquals(listOf(37002), connection.attempts)
    }

    @Test fun rejectedAuthorizationRequiresExplicitPairing() = runTest {
        val connection = Connection().apply { error = AdbAuthorizationRequired() }
        val recovery = LocalAdbRecovery(backgroundScope, connection, { 37002 }, { 37001 }, Store())
        recovery.onForeground(); runCurrent()
        assertEquals(AdbCapabilityState.Enabled(AdbRecoveryState.PairingRequired), recovery.state.value)
        advanceTimeBy(10000); runCurrent()
        assertEquals(listOf(37002), connection.attempts)
        assertEquals(0, connection.paired)
    }

    @Test fun lateDiscoveryCannotReconnectAfterDisablingCapability() = runTest {
        val pending = CompletableDeferred<Int>()
        val connection = Connection()
        val recovery = LocalAdbRecovery(backgroundScope, connection, { pending.await() }, { 37001 }, Store())
        recovery.onForeground(); runCurrent()
        recovery.setMode(AdbCapabilityMode.DISABLED); pending.complete(37002); runCurrent()
        assertTrue(connection.attempts.isEmpty())
        assertEquals(AdbCapabilityState.Disabled, recovery.state.value)
    }

    @Test fun unavailableWirelessServiceIsVisibleAndRetriedOnlyInForeground() = runTest {
        var discoveries = 0
        val recovery = LocalAdbRecovery(backgroundScope, Connection(), { discoveries++; throw AdbDiscoveryUnavailable(LocalAdbService.CONNECTION) }, { 37001 }, Store())
        recovery.onForeground(); runCurrent()
        assertEquals(AdbCapabilityState.Enabled(AdbRecoveryState.WaitingForWireless), recovery.state.value)
        recovery.onBackground(); advanceTimeBy(10000); runCurrent()
        assertEquals(1, discoveries)
        recovery.onForeground(); runCurrent()
        assertEquals(2, discoveries)
    }

    @Test fun enablingAgainPreservesIdentityAndAutomaticallyRestoresTransport() = runTest {
        val connection = Connection()
        val recovery = LocalAdbRecovery(backgroundScope, connection, { 37002 }, { 37001 }, Store())
        recovery.onForeground(); runCurrent()
        recovery.setMode(AdbCapabilityMode.DISABLED)
        recovery.setMode(AdbCapabilityMode.ENABLED); runCurrent()
        recovery.requireEnabled()
        assertEquals(AdbCapabilityState.Enabled(AdbRecoveryState.Connected(37002)), recovery.state.value)
        assertEquals(0, connection.paired)
        assertEquals(listOf(37002, 37002), connection.attempts)
    }

    @Test fun missingPairingServiceDoesNotUseConnectionPortOrPairAnything() = runTest {
        val connection = Connection()
        val recovery = LocalAdbRecovery(backgroundScope, connection, { 37002 },
            { throw AdbDiscoveryUnavailable(LocalAdbService.PAIRING) }, Store())
        val error = try { recovery.pair("123456"); null } catch (error: AdbDiscoveryUnavailable) { error }
        assertEquals(LocalAdbService.PAIRING, error?.service)
        assertEquals(0, connection.paired)
        assertEquals(AdbCapabilityState.Enabled(AdbRecoveryState.PairingRequired), recovery.state.value)
    }

    @Test fun disabledWhileDiscoveringPairingServiceCannotPairOrResume() = runTest {
        val pending = CompletableDeferred<Int>()
        val connection = Connection()
        val recovery = LocalAdbRecovery(backgroundScope, connection, { 37002 }, { pending.await() }, Store())
        val pairing = backgroundScope.launch {
            try { recovery.pair("123456") } catch (_: IllegalStateException) { }
        }
        runCurrent()
        val disabling = backgroundScope.launch { recovery.setMode(AdbCapabilityMode.DISABLED) }
        runCurrent()
        pending.complete(38001); runCurrent()
        pairing.join(); disabling.join()
        assertEquals(0, connection.paired)
        assertEquals(AdbCapabilityState.Disabled, recovery.state.value)
    }
}
