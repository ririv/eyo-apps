package com.ririv.infinity.androidprivilege;

import android.os.Bundle;

interface IPrivilegedCommand {
    Bundle poll();
    void terminate();
    void close();
}
