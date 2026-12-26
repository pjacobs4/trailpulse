package dev.trailpulse.phone

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.gms.wearable.*
import dev.trailpulse.core.*
import kotlinx.serialization.encodeToString

/** Call on a disk thread. Persist first, then acknowledge on both screens. */
object RecordingDecisions {
    fun resolve(context: Context,id: String,deleted: Boolean) {
        val db=RideDb.get(context)
        val finishedAt=db.pendingFinish()?.endedAt?:RideLive.finishedAt.value
        val changed=db.resolveFinish(id,deleted)
        val pending=db.pendingFinish()
        Handler(Looper.getMainLooper()).post {
            RideLive.pendingFinish.value=pending
            if(changed) {
                RideLive.sample.value=null
                RideLive.message.value=if(deleted) "Moved to Recently deleted · recover from Recordings" else "Saved · open Recordings to replay or upload"
            }
            val service=RecordingService.instance
            if(service!=null) service.decisionChanged()
            else Wearable.getDataClient(context).putDataItem(PutDataRequest.create("/ride/state").setData(wire.encodeToString(
                RideState(sentAt=System.currentTimeMillis(),imperial=context.getSharedPreferences("settings",0).getBoolean("imperial",false),
                    pendingFinishId=pending?.id.orEmpty(),finishedAt=pending?.endedAt?:finishedAt)).toByteArray()).setUrgent())
        }
    }
}
