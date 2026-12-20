package com.ririv.infinity.androidprivilege;

interface IDisplayInputSession {
    byte[] exchange(in byte[] request) = 0;
    void close() = 1;
}
