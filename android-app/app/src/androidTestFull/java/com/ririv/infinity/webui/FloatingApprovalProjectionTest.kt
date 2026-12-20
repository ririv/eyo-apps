package com.ririv.infinity.webui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ririv.infinity.debug.FloatingCardMock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingApprovalProjectionTest {
    private val projection = FloatingInteractionProjection(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun mockCatalogCoversEveryServerInteractionKind() {
        assertEquals(ServerInteractionKind.entries.toSet(), FloatingCardMock.entries.mapNotNull { it.serverKind() }.toSet())
        FloatingCardMock.entries.forEach { scenario ->
            assertTrue(scenario.name, scenario.build(scenario.name, projection).actions.isNotEmpty())
        }
    }

    @Test
    fun commandApprovalShowsRememberPrefixOnlyWhenOfferedAndKeepsItsExactRule() {
        val card = server(ServerInteractionKind.COMMAND_APPROVAL, """{
            "command":"printf demo",
            "availableDecisions":["accept",{"acceptWithExecpolicyAmendment":{"execpolicy_amendment":["printf"]}},"decline"]
        }""")
        assertEquals(listOf("accept", "commandRule", "decline"), card.actions.keys.toList())
        val remember = card.actions.getValue("commandRule")(JSONObject()).getJSONObject("decision")
        assertEquals("printf", remember.getJSONObject("acceptWithExecpolicyAmendment")
            .getJSONArray("execpolicy_amendment").getString(0))
        assertEquals("shield-check", card.projection.getJSONArray("actions").getJSONObject(1).getString("icon"))
    }

    @Test
    fun commandDeclineAndStopHaveDifferentIconsWithoutChangingTheDecisions() {
        val card = server(ServerInteractionKind.COMMAND_APPROVAL, """{"command":"printf demo"}""")
        assertFalse(card.actions.containsKey("commandRule"))
        val actions = card.projection.getJSONArray("actions")
        assertEquals(listOf("check", "close", "stop"), List(actions.length()) { actions.getJSONObject(it).getString("icon") })
        assertEquals("decline", card.actions.getValue("decline")(JSONObject()).getString("decision"))
        assertEquals("cancel", card.actions.getValue("cancel")(JSONObject()).getString("decision"))
    }

    @Test
    fun commandApprovalKeepsAgentScriptAndRawLaunchForDisplayOnly() {
        val params = JSONObject()
            .put("command", """/system/bin/sh -c "sh -c 'echo demo'" """.trimEnd())
            .put("infinityDisplayCommand", "sh -c 'echo demo'")
        val card = server(ServerInteractionKind.COMMAND_APPROVAL, params.toString())
        val command = card.projection.getJSONObject("command")
        assertEquals("sh -c 'echo demo'", command.getString("text"))
        assertEquals(params.getString("command"), command.getString("launchText"))
        assertEquals("accept", card.actions.getValue("accept")(JSONObject()).getString("decision"))
    }

    @Test
    fun firstSshConnectionShowsFingerprintAndSubmitsTheEnteredCredentials() {
        val card = ssh("notSaved", """{"type":"confirmFirstUse","observed":{"sha256Fingerprint":"SHA256:fixture"}}""")
        assertTrue(card.projection.getJSONArray("details").toString().contains("SHA256:fixture"))
        val body = card.projection.getJSONObject("body")
        assertEquals("nonempty", body.getJSONArray("fields").getJSONObject(1).getString("required"))
        assertEquals("remember", body.getJSONObject("footerToggle").getString("id"))
        val reply = card.actions.getValue("accept")(JSONObject("""{"username":" demo ","secret":"fixture","remember":true}"""))
        assertEquals("demo", reply.getString("username"))
        assertEquals("fixture", reply.getJSONObject("authentication").getString("password"))
        assertTrue(reply.getJSONObject("authentication").getBoolean("remember"))
    }

    @Test
    fun savedSshPasswordOnlyAppliesToTheOriginalUserAndChangedHostCanOnlyBeCancelled() {
        val card = ssh("saved", """{"type":"ready"}""")
        val approve = card.actions.getValue("accept")
        assertEquals("savedPassword",
            approve(JSONObject("""{"username":"demo","secret":""}""")).getJSONObject("authentication").getString("type"))
        assertThrows(IllegalArgumentException::class.java) {
            approve(JSONObject("""{"username":"other","secret":""}"""))
        }
        val changed = ssh("saved", """{"type":"hostKeyChanged","observed":{"sha256Fingerprint":"SHA256:new"},"trusted":{"sha256Fingerprint":"SHA256:old"}}""")
        assertEquals(setOf("decline"), changed.actions.keys)
        assertEquals("decline", changed.actions.getValue("decline")(JSONObject()).getString("type"))
    }

    @Test
    fun permissionActionsPreserveShownScopeAndRules() {
        val card = server(ServerInteractionKind.PERMISSION_APPROVAL, """{"permissions":{
            "network":{"enabled":true},
            "fileSystem":{"entries":[{"access":"write","path":{"type":"path","path":"/workspace/demo"}}]}
        }}""")
        assertEquals(2, card.projection.getJSONArray("permissions").length())
        val reply = card.actions.getValue("strictTurn")(JSONObject())
        assertEquals("turn", reply.getString("scope"))
        assertTrue(reply.getBoolean("strictAutoReview"))
        assertEquals("/workspace/demo", reply.getJSONObject("permissions").getJSONObject("fileSystem")
            .getJSONArray("entries").getJSONObject(0).getJSONObject("path").getString("path"))
        assertEquals("session", card.actions.getValue("session")(JSONObject()).getString("scope"))
    }

    @Test
    fun missingPatchDetailsStillPermitDecliningOrStopping() {
        val card = server(ServerInteractionKind.FILE_APPROVAL, "{}")
        assertEquals(setOf("decline", "cancel"), card.actions.keys)
        assertEquals("cancel", card.actions.getValue("cancel")(JSONObject()).getString("decision"))
    }

    @Test
    fun mcpMultiSelectionKeepsStructuredContentAndMetadata() {
        val card = server(ServerInteractionKind.MCP_FORM, """{"_meta":{"test":true},
            "requestedSchema":{"required":["options"],"properties":{
                "options":{"type":"array","items":{"type":"string","enum":["notes","summary"]}}
            }}}""")
        val options = JSONArray(listOf("notes", "summary"))
        val response = card.actions.getValue("reply")(JSONObject().put("options", options))
        assertEquals(options.toString(), response.getJSONObject("content").getJSONArray("options").toString())
        assertTrue(response.getJSONObject("_meta").getBoolean("test"))
    }

    @Test
    fun mcpAuthorizationIsASeparateActionThatDoesNotAnswerTheRequest() {
        val card = server(ServerInteractionKind.MCP_URL, """{"url":"https://auth.example.invalid/"}""")
        assertEquals("https://auth.example.invalid/", card.authorizationUrls.getValue("openUrl"))
        assertFalse(card.actions.containsKey("openUrl"))
        assertEquals("accept", card.actions.getValue("accept")(JSONObject()).getString("action"))
        val invalid = server(ServerInteractionKind.MCP_URL, """{"url":"file:///tmp/fixture"}""")
        assertTrue(invalid.authorizationUrls.isEmpty())
        assertEquals(setOf("decline"), invalid.actions.keys)
    }

    private fun ssh(status: String, verification: String) = projection.buildHost(NativeAppServerClient.HostRequest(
        "ssh", "executionApproval", JSONObject().put("request", JSONObject("""{
            "type":"connect",
            "profile":{"host":"demo.example.invalid","port":22,"username":"demo","authentication":{"type":"password"}},
            "passwordStatus":{"type":"$status"},
            "verification":$verification
        }""")),
    ))

    private fun server(kind: ServerInteractionKind, fields: String) =
        projection.build(NativeAppServerClient.Request("request", kind, JSONObject(fields)))
}
