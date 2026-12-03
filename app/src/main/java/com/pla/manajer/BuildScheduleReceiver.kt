package com.pla.manajer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pla.manajer.util.GithubApiHelper
import com.pla.manajer.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Penerima jadwal pembuatan (menu 34): pada jam yang dijadwalkan, memicu
 * workflow build repo lewat API GitHub — tetap tanpa membuka situs.
 */
class BuildScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val owner = intent.getStringExtra("owner") ?: return
        val repo = intent.getStringExtra("repo") ?: return
        val token = context.getSharedPreferences("pla_builder", Context.MODE_PRIVATE)
            .getString("token", "") ?: ""
        if (token.isEmpty()) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val ok = GithubApiHelper.dispatchFirstWorkflow(token, owner, repo)
                NotificationHelper(context).showFile(
                    "Pembuatan terjadwal",
                    if (ok) "Build $repo dipicu sesuai jadwal." else "Gagal memicu build terjadwal $repo.",
                    0
                )
            } finally {
                pending.finish()
            }
        }
    }
}
