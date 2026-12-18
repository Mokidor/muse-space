package top.niunaijun.blackboxa.view.main

import android.content.Context
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import top.niunaijun.blackbox.MarkKey
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * A separate opt-in. The signed v23 seal authenticates BOTH slots including
 * their independent boot counters. This file can only narrow a dispatch.
 * An excluded document never becomes a candidate, even if it vanishes.
 */
@RequiresApi(34)
internal class RestartGrant private constructor(
    val first: Int, val last: Int, private val all: Set<Record>,
    private val remaining: Set<Record>, private val bytes: ByteArray
) {
    data class Record(val number: String, val key: String, val identity: String)

    fun current(app: Context, owner: String) =
        MessageDigest.isEqual(bytes,read(file(app,owner)))

    // A missing excluded record may arrive later. Only the full original
    // signed set qualifies for a continuation, even after a valid shrink.
    fun complete(records: Set<Record>) = records == all && remaining == all

    fun check(cards: ColdCards, fresh: String?): String? = when {
        !remaining.containsAll(cards.outside) -> "restart_unknown"
        all.any { it.number in cards.otherNumbers } -> "restart_number"
        fresh != null && reserves(fresh) -> "restart_key"
        else -> null
    }

    fun reserves(key: String) = hash(key).let { value -> all.any { it.key == value } }

    fun replacement(app: Context, user: Int, owner: String, stamp: ByteArray, now: Int,
                    keep: Set<Record>): ByteArray {
        check(now >= last && remaining.containsAll(keep) && current(app,owner))
        return encode(user,owner,stamp,first,now,all,keep)
    }

    fun renew(app: Context, user: Int, owner: String, stamp: ByteArray, now: Int, keep: Set<Record>?) {
        check(now >= last && remaining.containsAll(keep ?: remaining) && current(app,owner))
        save(app,user,owner,stamp,first,now,all,keep ?: remaining)
    }

    companion object {
        private const val MAX = 64
        private const val SIZE = 12 + MAX * 97 + 32
        private fun file(app: Context, owner: String) = AtomicFile(File(app.noBackupFilesDir,"mt26-" + owner))
        fun present(app: Context,owner: String) = file(app,owner).baseFile.isFile
        fun revoke(app: Context,owner: String) {
            val store = file(app,owner)
            store.delete()
            check(!store.baseFile.exists())
        }

        // Fixed length hex strings provide value equality without retaining raw keys.
        private const val HEX = "0123456789abcdef"
        private fun hex(raw: ByteArray) = buildString {
            for (b in raw) {
                append(HEX[b.toInt() shr 4 and 15])
                append(HEX[b.toInt() and 15])
            }
        }
        fun hash(text: String) = hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
        fun number(id: Int) = hash("task/$id")

        private fun read(store: AtomicFile): ByteArray {
            val size = store.baseFile.length()
            require(size in 44L..SIZE.toLong())
            val raw = ByteArray(size.toInt())
            DataInputStream(store.openRead()).use { it.readFully(raw); require(it.read() == -1) }
            return raw
        }

        private fun mac(user: Int,owner: String,stamp: ByteArray,body: ByteArray) =
            MarkKey.mac(MarkKey.derive(owner,"restart-v26"),"only-ab/v26/$user/$owner",stamp + body)

        fun load(app: Context,user: Int,owner: String,stamp: ByteArray,now: Int): RestartGrant? {
            if (!present(app,owner)) return null
            val raw = read(file(app,owner))
            val body = raw.copyOf(raw.size-32)
            require(MessageDigest.isEqual(mac(user,owner,stamp,body),raw.copyOfRange(body.size,raw.size)))
            val input = DataInputStream(ByteArrayInputStream(body))
            val first = input.readInt()
            val last = input.readInt()
            val count = input.readInt()
            require(first >= 0 && last in first..now && count in 0..MAX && body.size == 12 + count*97)
            val records = mutableSetOf<Record>()
            val keep = mutableSetOf<Record>()
            fun next() = hex(ByteArray(32).also { input.readFully(it) })
            repeat(count) {
                val r = Record(next(),next(),next())
                require(records.none { it.key == r.key || it.number == r.number })
                records.add(r)
                if (input.readBoolean()) keep.add(r)
            }
            return RestartGrant(first,last,records,keep,raw)
        }

        fun authorize(app: Context,user: Int,owner: String,stamp: ByteArray,now: Int,cards: ColdCards) {
            check(!present(app,owner) && now >= 0)
            save(app,user,owner,stamp,now,now,cards.outside,cards.outside)
        }

        private fun save(app: Context,user: Int,owner: String,stamp: ByteArray,first: Int,last: Int,
                         all: Set<Record>,keep: Set<Record>) {
            publish(app,owner,encode(user,owner,stamp,first,last,all,keep))
        }

        private fun encode(user: Int,owner: String,stamp: ByteArray,first: Int,last: Int,
                           all: Set<Record>,keep: Set<Record>): ByteArray {
            require(all.size <= MAX)
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use { out ->
                out.writeInt(first)
                out.writeInt(last)
                out.writeInt(all.size)
                for (r in all.sortedBy { it.identity }) {
                    for (value in listOf(r.number,r.key,r.identity)) {
                        require(value.length == 64)
                        for (i in value.indices step 2) out.writeByte(value.substring(i,i+2).toInt(16))
                    }
                    out.writeBoolean(r in keep)
                }
            }
            val body = bytes.toByteArray()
            return body + mac(user,owner,stamp,body)
        }

        fun snapshot(app: Context,owner: String) = read(file(app,owner))

        fun publish(app: Context,owner: String,raw: ByteArray) {
            val store = file(app,owner)
            val output = store.startWrite()
            try {
                output.write(raw)
                store.finishWrite(output)
            } catch (e: Exception) { store.failWrite(output); throw e }
            check(MessageDigest.isEqual(raw,read(store)))
        }
    }
}
