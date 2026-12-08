package com.mltracker

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/*
 * Mode layar (cadangan kalau sendUssdRequest ditolak XL/HP):
 * app membuka dialer asli (ACTION_CALL "*808#"), lalu KuotaUssdService membaca popup USSD,
 * mengetik pilihan menu ("Langkah lanjutan") + menekan Kirim, dan menangkap teks balasan terakhir.
 */

object KuotaUssdAcc {
    @Volatile var active = false
    @Volatile var steps: List<String> = emptyList()
    @Volatile var stepIdx = 0
    @Volatile var lastMsg = ""
    @Volatile var waiting = false
    @Volatile var result: String? = null
    @Volatile private var latch: CountDownLatch? = null

    /** True kalau layanan Aksesibilitas Lexiaa sudah dinyalakan di Pengaturan. */
    fun isEnabled(ctx: Context): Boolean {
        return try {
            if (Settings.Secure.getInt(ctx.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) return false
            val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val cn = ComponentName(ctx, KuotaUssdService::class.java)
            list.split(':').any {
                it.equals(cn.flattenToString(), true) || it.equals(cn.flattenToShortString(), true)
            }
        } catch (e: Exception) { false }
    }

    fun finish(msg: String) {
        result = msg
        active = false
        latch?.countDown()
    }

    /** Pilih akun telepon XL supaya Android tidak menanyakan "pakai SIM yang mana". */
    private fun xlAccount(ctx: Context): android.telecom.PhoneAccountHandle? = try {
        val tm = ctx.getSystemService(TelecomManager::class.java)
        tm.callCapablePhoneAccounts.firstOrNull {
            (tm.getPhoneAccount(it)?.label?.toString() ?: "").contains("xl", true)
        }
    } catch (e: Exception) { null }

    /** Jalankan satu sesi USSD lewat dialer. Blocking (maks 45 dtk). Hasil: (teks balasan, error). */
    fun run(ctx: Context, code: String, menuSteps: List<String>): Pair<String?, String?> {
        if (!isEnabled(ctx)) return null to "Layanan Aksesibilitas Lexiaa belum aktif"
        val l = CountDownLatch(1)
        latch = l
        steps = menuSteps
        stepIdx = 0
        lastMsg = ""
        waiting = false
        result = null
        active = true
        try {
            val i = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(code)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            xlAccount(ctx)?.let { i.putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) }
            ctx.startActivity(i)
            if (!l.await(45, TimeUnit.SECONDS)) {
                return null to "Popup USSD tidak terbaca (timeout). Kalau dialer tidak terbuka sendiri, izinkan 'Tampil di atas app lain' dan jalankan dari layar app."
            }
            return result to null
        } catch (e: SecurityException) {
            return null to "Izin Telepon belum diberikan"
        } catch (e: Exception) {
            return null to "Gagal membuka dialer: ${e.message}"
        } finally {
            active = false
        }
    }
}

class KuotaUssdService : AccessibilityService() {
    companion object {
        private val SEND = listOf("send", "kirim", "reply", "balas", "jawab", "ok", "oke")
        private val CANCEL = setOf("cancel", "batal", "tutup", "dismiss", "close")
        private val BTN = SEND.toSet() + CANCEL
    }

    private val handler = Handler(Looper.getMainLooper())
    private val work = Runnable { try { process() } catch (e: Exception) { } }

    override fun onServiceConnected() {
        super.onServiceConnected()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!KuotaUssdAcc.active) return
        // tunggu isi jendela stabil sebelum dibaca
        handler.removeCallbacks(work)
        handler.postDelayed(work, 450)
    }

    override fun onInterrupt() { }

    override fun onDestroy() {
        handler.removeCallbacks(work)
        super.onDestroy()
    }

    private fun label(n: AccessibilityNodeInfo): String = (n.text?.toString() ?: "").trim().lowercase()

    private fun collect(
        n: AccessibilityNodeInfo?, texts: MutableList<String>,
        edits: MutableList<AccessibilityNodeInfo>, btns: MutableList<AccessibilityNodeInfo>
    ) {
        if (n == null) return
        val cls = n.className?.toString() ?: ""
        val t = n.text?.toString()
        when {
            cls.endsWith("EditText") -> edits.add(n)
            cls.endsWith("Button") || (n.isClickable && label(n) in BTN) -> btns.add(n)
            !t.isNullOrBlank() -> texts.add(t.trim())
        }
        for (i in 0 until n.childCount) collect(n.getChild(i), texts, edits, btns)
    }

    private fun click(n: AccessibilityNodeInfo?) {
        var x = n
        var depth = 0
        while (x != null && depth < 3) {
            if (x.isClickable && x.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            x = x.parent
            depth++
        }
    }

    private fun process() {
        val st = KuotaUssdAcc
        if (!st.active) return
        val root = rootInActiveWindow ?: return
        val pkg = (root.packageName?.toString() ?: "").lowercase()
        if (!(pkg.contains("phone") || pkg.contains("dialer") || pkg.contains("telecom") ||
                pkg.contains("incallui") || pkg.contains("mmi"))) return

        val texts = ArrayList<String>()
        val edits = ArrayList<AccessibilityNodeInfo>()
        val btns = ArrayList<AccessibilityNodeInfo>()
        collect(root, texts, edits, btns)
        val msg = texts.joinToString("\n").trim()
        if (msg.isEmpty() && edits.isEmpty()) return

        // layar "USSD code running..." sebelum balasan datang: abaikan
        val low = msg.lowercase()
        if (edits.isEmpty() && msg.length < 80 &&
            (low.contains("running") || low.contains("sedang berjalan") || low.contains("mmi"))) return

        // sudah kirim pilihan tadi, tunggu isi popup berganti
        if (st.waiting && msg == st.lastMsg) return

        if (st.stepIdx < st.steps.size && edits.isNotEmpty()) {
            val s = st.steps[st.stepIdx]
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, s)
            edits[0].performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            edits[0].performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            val send = SEND.firstNotNullOfOrNull { want -> btns.firstOrNull { label(it) == want } }
            st.stepIdx++
            st.lastMsg = msg
            st.waiting = true
            handler.postDelayed({ click(send) }, 300)
            return
        }

        // balasan terakhir: simpan, lalu tutup popup
        st.finish(msg)
        val d = btns.firstOrNull { label(it) in CANCEL }
            ?: SEND.firstNotNullOfOrNull { want -> btns.firstOrNull { label(it) == want } }
        if (d != null) click(d) else performGlobalAction(GLOBAL_ACTION_BACK)
    }
}
