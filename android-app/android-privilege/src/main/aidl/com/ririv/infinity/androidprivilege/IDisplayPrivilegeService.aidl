package com.ririv.infinity.androidprivilege;
import com.ririv.infinity.androidprivilege.IDisplayInputSession;
import com.ririv.infinity.androidprivilege.IDisplayOutput;
import com.ririv.infinity.androidprivilege.IPrivilegedCommand;
import android.view.Surface;
import android.os.Bundle;

interface IDisplayPrivilegeService {
    int getUid() = 0;
    void launch(int displayId, String component) = 1;
    IDisplayInputSession openInput(int displayId, int width, int height, IBinder owner) = 2;
    IDisplayOutput createDisplay(in Surface surface, int width, int height, int density, float refreshRate, IBinder owner) = 3;
    Bundle capturePrimaryScreen() = 5;
    IDisplayInputSession openPrimaryInput(int width, int height, int rotation, IBinder owner) = 6;
    IPrivilegedCommand startCommand(in String[] argv, String cwd, IBinder owner) = 7;
    @nullable Bundle primaryGuidanceTarget() = 8;
    void destroy() = 16777114;
}
