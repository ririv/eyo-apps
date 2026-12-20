package com.ririv.infinity.androidprivilege;
import android.view.Surface;
import android.os.Bundle;

interface IDisplayOutput {
    int getDisplayId();
    void attach(in Surface surface, int width, int height, int density);
    void close();
    Bundle handoffCandidate(int rootTaskId, boolean toPrimary);
    void handoffTask(int rootTaskId, String component, boolean toPrimary);
    Bundle tasks();
    Bundle taskAppearance(int rootTaskId, String component);
    boolean focusTask(int rootTaskId);
    boolean closeTask(int rootTaskId);
}
