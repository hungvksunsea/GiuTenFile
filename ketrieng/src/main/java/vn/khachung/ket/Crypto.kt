package vn.khachung.ket

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Mã hoá:
 *  - Khoá chính (AES-256) sinh ngẫu nhiên, được "bọc" bằng khoá nằm trong chip bảo mật
 *    Android Keystore (không thể lấy ra khỏi máy). Chép thư mục dữ liệu sang máy khác cũng không mở được.
 *  - Mỗi tệp được mã hoá AES-256-GCM theo từng khối 256 KB (chống sửa/cắt xén dữ liệu).
 *  - Mã PIN lưu dạng băm PBKDF2-SHA256 có muối, không lưu PIN gốc.
 */
object Crypto {
    private const val KS_ALIAS = "ket_rieng_wrap"
    private const val PREF = "ket_crypto"
    private val rnd = SecureRandom()

    @Volatile private var master: SecretKey? = null

    fun random(n: Int): ByteArray = ByteArray(n).also { rnd.nextBytes(it) }

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KS_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KS_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    @Synchronized
    fun masterKey(ctx: Context): SecretKey {
        master?.let { return it }
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val wrapped = sp.getString("wrapped", null)
        val key: SecretKey
        if (wrapped == null) {
            val raw = random(32)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, keystoreKey())
            val ct = c.doFinal(raw)
            val blob = c.iv + ct
            sp.edit().putString("wrapped", Base64.encodeToString(blob, Base64.NO_WRAP)).commit()
            key = SecretKeySpec(raw, "AES")
        } else {
            val blob = Base64.decode(wrapped, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(128, blob, 0, 12))
            val raw = c.doFinal(blob, 12, blob.size - 12)
            key = SecretKeySpec(raw, "AES")
        }
        master = key
        return key
    }

    fun forgetMaster() { master = null }

    /** PBKDF2-SHA256. */
    fun pbkdf2(secret: CharArray, salt: ByteArray, iter: Int, bytes: Int = 32): ByteArray {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return f.generateSecret(PBEKeySpec(secret, salt, iter, bytes * 8)).encoded
    }

    fun constEq(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    // ---------------- Luồng mã hoá theo khối ----------------

    private val MAGIC = byteArrayOf('K'.code.toByte(), 'E'.code.toByte(), 'T'.code.toByte(), '1'.code.toByte())
    const val CHUNK = 256 * 1024

    private fun aad(index: Long, last: Boolean): ByteArray =
        ByteBuffer.allocate(9).putLong(index).put(if (last) 1 else 0).array()

    /** Ghi dữ liệu đã mã hoá ra [out]. Gọi close() để ghi khối cuối. */
    class EncOut(out: OutputStream, private val key: SecretKey) : OutputStream() {
        private val o = DataOutputStream(out)
        private val buf = ByteArray(CHUNK)
        private var n = 0
        private var index = 0L
        private var closed = false

        init { o.write(MAGIC) }

        private fun emit(last: Boolean) {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            val iv = random(12)
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            c.updateAAD(aad(index, last))
            val ct = c.doFinal(buf, 0, n)
            o.writeByte(if (last) 1 else 0)
            o.write(iv)
            o.writeInt(ct.size)
            o.write(ct)
            index++
            n = 0
        }

        override fun write(b: Int) {
            if (n == CHUNK) emit(false)
            buf[n++] = b.toByte()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var p = off
            var left = len
            while (left > 0) {
                if (n == CHUNK) emit(false)
                val k = minOf(left, CHUNK - n)
                System.arraycopy(b, p, buf, n, k)
                n += k; p += k; left -= k
            }
        }

        override fun flush() { o.flush() }

        override fun close() {
            if (closed) return
            closed = true
            emit(true)
            o.flush()
            o.close()
        }
    }

    /** Đọc dữ liệu đã mã hoá; báo lỗi nếu tệp bị sửa hoặc bị cắt cụt. */
    class DecIn(input: InputStream, private val key: SecretKey) : InputStream() {
        private val i = DataInputStream(input)
        private var buf = ByteArray(0)
        private var pos = 0
        private var index = 0L
        private var done = false

        init {
            val m = ByteArray(4)
            i.readFully(m)
            if (!m.contentEquals(MAGIC)) throw IOException("Không phải tệp của Két Riêng")
        }

        private fun next(): Boolean {
            if (done) return false
            val flag = try { i.readByte().toInt() } catch (e: EOFException) {
                throw IOException("Tệp bị cắt cụt")
            }
            val last = flag == 1
            val iv = ByteArray(12); i.readFully(iv)
            val len = i.readInt()
            if (len < 16 || len > CHUNK + 16) throw IOException("Tệp hỏng")
            val ct = ByteArray(len); i.readFully(ct)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            c.updateAAD(aad(index, last))
            buf = try { c.doFinal(ct) } catch (e: Exception) { throw IOException("Sai khoá hoặc tệp bị sửa") }
            pos = 0
            index++
            if (last) done = true
            return true
        }

        override fun read(): Int {
            while (pos >= buf.size) { if (!next()) return -1 }
            return buf[pos++].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (pos >= buf.size) { if (!next()) return -1 }
            val k = minOf(len, buf.size - pos)
            System.arraycopy(buf, pos, b, off, k)
            pos += k
            return k
        }

        override fun available(): Int = buf.size - pos

        override fun close() { i.close() }
    }
}
