package com.filemanager.services;

import android.app.IntentService;
import android.content.Intent;
import android.os.Bundle;

import com.filemanager.utils.TermuxCommandBridge;

public class TermuxCommandResultService extends IntentService {

    public TermuxCommandResultService() {
        super("TermuxCommandResultService");
    }

    @Override
    protected void onHandleIntent(Intent intent) {
        if (intent == null) return;
        int executionId = intent.getIntExtra(TermuxCommandBridge.EXTRA_EXECUTION_ID, -1);
        Bundle result = intent.getBundleExtra(TermuxCommandBridge.EXTRA_RESULT_BUNDLE);
        if (result == null) {
            Bundle extras = intent.getExtras();
            if (extras != null) {
                result = new Bundle(extras);
                result.remove(TermuxCommandBridge.EXTRA_EXECUTION_ID);
            }
        }
        if (executionId >= 0) {
            TermuxCommandBridge.deliverResult(executionId, result != null ? result : Bundle.EMPTY);
        }
    }
}
