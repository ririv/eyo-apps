package com.ririv.infinity.webui;

import static org.junit.Assert.assertTrue;

import com.ririv.infinity.floatingchat.NativeShellHighlight;
import org.junit.Test;

public class ShellHighlightDeviceTest {
    @Test
    public void shellGrammarRunsOnAndroidWithoutOpeningAnApproval() {
        verifyProductionHighlighter();
    }

    private static void verifyProductionHighlighter() {
        String command = "/system/bin/sh -c 'if true; then echo \"中文🧪 ${TMPDIR}\" | cat; fi'";
        int[] spans = NativeShellHighlight.INSTANCE.highlight(command);
        assertTrue(contains(command, spans, 2, "if"));
        assertTrue(contains(command, spans, 3, "\"中文🧪 ${TMPDIR}\""));
        assertTrue(contains(command, spans, 4, "TMPDIR"));
        assertTrue(contains(command, spans, 4, "|"));
    }

    private static boolean contains(String command, int[] spans, int kind, String token) {
        for (int i = 0; i < spans.length; i += 3) {
            if (spans[i + 2] == kind && command.substring(spans[i], spans[i + 1]).equals(token)) {
                return true;
            }
        }
        return false;
    }
}
