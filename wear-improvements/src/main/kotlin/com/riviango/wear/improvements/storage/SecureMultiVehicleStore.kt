package com.riviango.wear.improvements.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.riviango.gen2.VehicleKeyRecord
import com.riviango.gen2.VehicleModel
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) storage for Rivian session tokens,
 * phone EC private key, and per-vehicle [VehicleKeyRecord] entries.
 *
 * Fixes three critical RivianGo Wear v1.0.0 issues:
 * 1. Plaintext `SharedPreferences` storage of `user_session_token` & P-256 private key.
 * 2. Single-vehicle overwrite bug (`WatchKeyManager` only stored one `vehiclePublicKey`).
 * 3. Avoids deprecated `androidx.security:security-crypto` while using native KeyStore AES-GCM.
 */
class SecureMultiVehicleStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun savePrivateKey(privateKeyEncoded: String) {
        putEncrypted(KEY_PHONE_PRIVATE_KEY, privateKeyEncoded)
    }

    fun getPrivateKey(): String? = getDecrypted(KEY_PHONE_PRIVATE_KEY)

    /**
     * Stores an enrollment private key bound to a specific [vehicleId], preventing a second
     * vehicle's enrollment from overwriting the first vehicle's signing key.
     */
    fun savePrivateKeyForVehicle(vehicleId: String, privateKeyEncoded: String) {
        require(vehicleId.isNotBlank()) { "vehicleId must not be blank" }
        val all = loadPrivateKeyMap().toMutableMap()
        all[vehicleId] = privateKeyEncoded
        putEncrypted(KEY_VEHICLE_PRIVATE_KEYS, serializeStringMapJson(all))
    }

    /**
     * Returns the private key enrolled for [vehicleId], falling back to the legacy single key
     * if this watch was upgraded from single-key storage.
     */
    fun getPrivateKeyForVehicle(vehicleId: String): String? =
        loadPrivateKeyMap()[vehicleId] ?: getPrivateKey()

    fun removePrivateKeyForVehicle(vehicleId: String) {
        val all = loadPrivateKeyMap().toMutableMap()
        if (all.remove(vehicleId) != null) {
            putEncrypted(KEY_VEHICLE_PRIVATE_KEYS, serializeStringMapJson(all))
        }
    }

    private fun loadPrivateKeyMap(): Map<String, String> {
        val jsonStr = getDecrypted(KEY_VEHICLE_PRIVATE_KEYS) ?: return emptyMap()
        return parseStringMapJson(jsonStr)
    }

    fun saveSessionToken(token: String) {
        putEncrypted(KEY_USER_SESSION_TOKEN, token)
    }

    fun getSessionToken(): String? = getDecrypted(KEY_USER_SESSION_TOKEN)

    fun saveVehicleRecord(record: VehicleKeyRecord) {
        val all = loadAllVehicleRecords().toMutableMap()
        all[record.vehicleId] = record
        persistVehicleMap(all)
    }

    fun getVehicleRecord(vehicleId: String): VehicleKeyRecord? =
        loadAllVehicleRecords()[vehicleId]

    fun loadAllVehicleRecords(): Map<String, VehicleKeyRecord> {
        val jsonStr = getDecrypted(KEY_VEHICLE_RECORDS) ?: return emptyMap()
        return parseVehicleMapJson(jsonStr)
    }

    fun removeVehicleRecord(vehicleId: String) {
        val all = loadAllVehicleRecords().toMutableMap()
        if (all.remove(vehicleId) != null) {
            persistVehicleMap(all)
        }
        removePrivateKeyForVehicle(vehicleId)
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private fun persistVehicleMap(map: Map<String, VehicleKeyRecord>) {
        putEncrypted(KEY_VEHICLE_RECORDS, serializeVehicleMapJson(map))
    }

    private fun putEncrypted(key: String, plaintext: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + ciphertext.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ciphertext, 0, packed, 1 + iv.size, ciphertext.size)
        prefs.edit().putString(key, Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    private fun getDecrypted(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        return try {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            if (packed.size < 2) return null
            val ivLen = packed[0].toInt() and 0xFF
            if (packed.size <= 1 + ivLen) return null
            val iv = packed.copyOfRange(1, 1 + ivLen)
            val ciphertext = packed.copyOfRange(1 + ivLen, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "riviango_wear_master_aes_gcm_v2"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        private const val PREFS_NAME = "riviango_wear_secure_v2"
        private const val KEY_PHONE_PRIVATE_KEY = "enc_phone_private_key"
        private const val KEY_VEHICLE_PRIVATE_KEYS = "enc_vehicle_private_keys_v2"
        private const val KEY_USER_SESSION_TOKEN = "enc_user_session_token"
        private const val KEY_VEHICLE_RECORDS = "enc_vehicle_records_v2"

        internal fun serializeStringMapJson(map: Map<String, String>): String {
            val root = JSONObject()
            for ((k, v) in map) {
                root.put(k, v)
            }
            return root.toString()
        }

        internal fun parseStringMapJson(json: String): Map<String, String> {
            val root = JSONObject(json)
            val result = LinkedHashMap<String, String>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = root.optString(k, "")
                if (v.isNotEmpty()) result[k] = v
            }
            return result
        }

        internal fun serializeVehicleMapJson(map: Map<String, VehicleKeyRecord>): String {
            val root = JSONObject()
            for ((id, rec) in map) {
                val obj = JSONObject()
                obj.put("vehicleId", rec.vehicleId)
                obj.put("vin", rec.vin)
                obj.put("nickname", rec.nickname)
                obj.put("model", rec.model.apiCode)
                if (rec.modelYear != null) obj.put("modelYear", rec.modelYear)
                obj.put("vasVehicleId", rec.vasVehicleId)
                obj.put("vehiclePublicKeyHex", rec.vehiclePublicKeyHex)
                obj.put("vasPhoneId", rec.vasPhoneId)
                obj.put("identityId", rec.identityId)
                obj.put("isPaired", rec.isPaired)
                val features = JSONObject()
                rec.supportedFeatures.forEach { (k, v) -> features.put(k, v) }
                obj.put("supportedFeatures", features)
                root.put(id, obj)
            }
            return root.toString()
        }

        internal fun parseVehicleMapJson(json: String): Map<String, VehicleKeyRecord> {
            val root = JSONObject(json)
            val result = LinkedHashMap<String, VehicleKeyRecord>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val obj = root.optJSONObject(id) ?: continue
                val featuresObj = obj.optJSONObject("supportedFeatures")
                val features = LinkedHashMap<String, String>()
                if (featuresObj != null) {
                    val fKeys = featuresObj.keys()
                    while (fKeys.hasNext()) {
                        val fk = fKeys.next()
                        features[fk] = featuresObj.optString(fk, "")
                    }
                }
                result[id] = VehicleKeyRecord(
                    vehicleId = obj.optString("vehicleId", id),
                    vin = obj.optString("vin", "").takeIf { it.isNotEmpty() },
                    nickname = obj.optString("nickname", "").takeIf { it.isNotEmpty() },
                    model = VehicleModel.fromApiString(obj.optString("model", "")),
                    modelYear = if (obj.has("modelYear") && !obj.isNull("modelYear")) obj.optInt("modelYear") else null,
                    vasVehicleId = obj.optString("vasVehicleId", "").takeIf { it.isNotEmpty() },
                    vehiclePublicKeyHex = obj.optString("vehiclePublicKeyHex", "").takeIf { it.isNotEmpty() },
                    vasPhoneId = obj.optString("vasPhoneId", "").takeIf { it.isNotEmpty() },
                    identityId = obj.optString("identityId", "").takeIf { it.isNotEmpty() },
                    isPaired = obj.optBoolean("isPaired", false),
                    supportedFeatures = features,
                )
            }
            return result
        }
    }
}
