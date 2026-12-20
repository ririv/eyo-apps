package com.ririv.infinity.androiddeviceapi.apis

import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object JobSchedulerApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val jobScheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        if (jobScheduler == null) {
            ResultReturner.returnPlainText(receiver, intent, "JobScheduler is unavailable\n")
            return
        }

        when (intent.getStringExtra(ApiContract.EXTRA_ACTION) ?: ApiContract.ACTION_LIST) {
            ApiContract.ACTION_LIST -> {
                val items = JSONArray()
                jobScheduler.allPendingJobs.forEach { job ->
                    items.put(
                        JSONObject()
                            .put("id", job.id)
                            .put("service", job.service.flattenToShortString())
                            .put("periodic", job.isPeriodic)
                            .put("persisted", job.isPersisted)
                            .put("interval_millis", job.intervalMillis)
                            .put("flex_millis", job.flexMillis),
                    )
                }
                ResultReturner.returnPlainText(receiver, intent, JSONObject().put("jobs", items).toString() + "\n")
            }

            ApiContract.ACTION_DELETE, ApiContract.ACTION_STOP -> {
                val id = intent.getIntExtra(ApiContract.EXTRA_VALUE, Int.MIN_VALUE)
                if (id == Int.MIN_VALUE) {
                    ResultReturner.returnPlainText(receiver, intent, "JobScheduler id is required\n")
                    return
                }
                jobScheduler.cancel(id)
                ResultReturner.returnPlainText(receiver, intent, JSONObject().put("cancelled", true).put("id", id).toString() + "\n")
            }

            else -> ResultReturner.returnPlainText(
                receiver,
                intent,
                "JobScheduler schedule action is not implemented without a task execution contract\n",
            )
        }
    }
}
