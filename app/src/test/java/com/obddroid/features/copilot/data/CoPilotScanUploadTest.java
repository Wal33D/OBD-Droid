package com.obddroid.features.copilot.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/**
 * Review P-2 (obd-jln.6): a scan report goes to OpenAI only with consent, and the files sent in a
 * conversation are remembered so deleting the conversation deletes them.
 */
public class CoPilotScanUploadTest {

    @Test
    public void scanUploadNeedsTheBuildTheSwitchTheConsentDialogAndTheAttachSwitch() {
        assertTrue(CoPilotConsent.allowsScanUpload(true, true, true, true));
        assertFalse(CoPilotConsent.allowsScanUpload(false, true, true, true));
        assertFalse(CoPilotConsent.allowsScanUpload(true, false, true, true));
        assertFalse(CoPilotConsent.allowsScanUpload(true, true, false, true));
        assertFalse(CoPilotConsent.allowsScanUpload(false, false, false, false));
    }

    @Test
    public void turningOffAttachScanReportsStopsTheUpload() {
        // obd-8xg: the "Attach scan reports to CoPilot" switch is honoured, not decorative
        assertFalse(CoPilotConsent.allowsScanUpload(true, true, true, false));
    }

    @Test
    public void fileIdsAreAddedOnceAndKeepTheirOrder() {
        String json = AgentThreadManager.addFileId(null, "file-a");
        json = AgentThreadManager.addFileId(json, "file-b");
        json = AgentThreadManager.addFileId(json, "file-a");
        assertEquals(Arrays.asList("file-a", "file-b"), AgentThreadManager.parseFileIds(json));
    }

    @Test
    public void emptyOrUnreadableFileListsReadAsNoFiles() {
        assertEquals(Collections.emptyList(), AgentThreadManager.parseFileIds(null));
        assertEquals(Collections.emptyList(), AgentThreadManager.parseFileIds(""));
        assertEquals(Collections.emptyList(), AgentThreadManager.parseFileIds("not json"));
        assertEquals(Collections.emptyList(), AgentThreadManager.parseFileIds("[\"\"]"));
        assertEquals(Collections.emptyList(),
            AgentThreadManager.parseFileIds(AgentThreadManager.addFileId(null, "")));
    }

    @Test
    public void onlyNotFoundCountsAsAlreadyDeleted() {
        assertTrue(new AgentApiClient.ApiException(404, "{}").isNotFound());
        assertFalse(new AgentApiClient.ApiException(401, "{}").isNotFound());
        assertFalse(new AgentApiClient.ApiException(500, "{}").isNotFound());
        assertEquals("API error (HTTP 401): bad key", new AgentApiClient.ApiException(401, "bad key").getMessage());
    }
}
