package com.ririv.infinity.androidprivilege

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** 一次性 Binder 交接；仅接受 shell/root，且必须命中宿主预先登记的随机请求。 */
class DisplayPrivilegeRendezvous : ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        check(Binder.getCallingUid() in setOf(0, 2000)) { "只允许已授权的 shell/root 交接显示服务" }
        require(method == "attach")
        val pending = checkNotNull(requests[arg]) { "显示服务交接请求已失效" }
        check(pending.complete(checkNotNull(extras?.getBinder("service")))) { "显示服务已交接" }
        return Bundle.EMPTY
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = error("不提供数据查询")
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = error("不提供数据写入")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("不提供数据删除")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = error("不提供数据更新")
    companion object {
        private val requests = ConcurrentHashMap<String, CompletableFuture<IBinder>>()
        fun register(): String = UUID.randomUUID().toString().also { requests[it] = CompletableFuture() }
        fun await(ticket: String): IDisplayPrivilegeService = try {
            IDisplayPrivilegeService.Stub.asInterface(checkNotNull(requests[ticket]).get(5, TimeUnit.SECONDS))
        } finally { requests.remove(ticket) }
        fun cancel(ticket: String) { requests.remove(ticket)?.cancel(false) }
    }
}
