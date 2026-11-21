package com.example.task_app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.json.JSONObject

class LiveSyncSetupTest {
    private val prefix = "obsidian://setuplivesync?settings="
    private val passphrase = "fixture-日本語 "
    private val currentWindow = 2_900L * 604_800_000

    // Fixed fixtures generated with Node crypto, independent of the Android implementation.
    private val persistent =
        "%25%24AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQECAgICAgICAgICAgIDAwMDAwMDAwMDAwMDAwMDAw" +
        "MDAwMDAwMDAwMDAwMDAyxJtA6yqJNqG3ZVnuqMBTkbsgap2EuiA0rcpCDWBZfwi03gbW5y3j6e6ViE2n1bmTabf3" +
        "MHkQeXKVlQgKv4nciVvKL2Cn%2BKGffN5jGTj1YpR5%2Fhq1cfVAuSlJ3H7r6320nCDO3f%2FMh5KkhXEIMO0c3O" +
        "i4JVoMfflJVTYO0ObVjqplXoeab3iwg3v%2BaMPkpuICYQQid4Lws%3D"

    private val ephemeral =
        "%25%24BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQFBQUFBQUFBQUFBQUGBgYGBgYGBgYGBgYGBgYGBg" +
        "YGBgYGBgYGBgYGBgYGBoVN8vGdVPmCkPrNB37jCYGcvTMhtiW3YH%2BGZ9eAmK1rEu%2BLwUkQv8DmXWpCO762ND" +
        "0HFRjg506UeGlc4M1j0kH2dMJHqNVomQiKYsLi2KQA2kBNZ%2BFS2J%2F1wiSgOtKNWjaRGz4BffpJsdD09x5J%2" +
        "FD5JbAByBFefGhPaWV03%2BdJe54DsW%2Bu0EYfvZKZ63WA6q9ImSBV%2FPddRdTImA5W6RPJAhjgwyTmZ%2FYKK" +
        "2iBW7eDNfuOG4nHH2mRR"

    @Test
    fun opensPersistentSetupUriWithUnicodeAndTrailingSpaceInPassphrase() {
        val settings = openSetupUri(prefix + persistent + " ", passphrase) { currentWindow }
        assertEquals("https://vault.example/couch", settings.url.toString())
        assertEquals("https://vault.example/couch/notes", VaultConnection(settings).scope)
        assertEquals("notes", settings.database)
        assertEquals("sync-user", settings.username)
        assertEquals("fixture-password", settings.password)
    }

    @Test
    fun opensActiveCouchDbProfileWithEncodedCredentialsAndNonDefaultPort() {
        val settings = openSetupUri(prefix + ephemeral, passphrase) { currentWindow }
        assertEquals("https://vault.example:8443/couch", settings.url.toString())
        assertEquals("notes", settings.database)
        assertEquals("sync@user", settings.username)
        assertEquals("p+%:word", settings.password)
    }

    @Test
    fun preservesTheVaultEncryptionAndDocumentIdentitySettings() {
        val setup = readCouchSettings(JSONObject("""
            {
                "couchDB_URI": "https://vault.example/couch",
                "couchDB_DBNAME": "notes",
                "couchDB_USER": "sync",
                "couchDB_PASSWORD": "fixture-password",
                "encrypt": true,
                "passphrase": "fixture-vault-key",
                "usePathObfuscation": true,
                "encryptInternalMetadata": true,
                "E2EEAlgorithm": "v2",
                "enableCompression": false,
                "idDerivationVersion": 1,
                "idDerivationKey": "fixture-id-key",
                "pathNormalizationVersion": 1
            }
        """.trimIndent()))
        assertEquals("fixture-vault-key", setup.format.getString("passphrase"))
        assertEquals("fixture-vault-key", setup.format.getString("obfuscatePassphrase"))
        assertEquals(true, setup.format.getBoolean("encryptInternalMetadata"))
        assertEquals("v2", setup.format.getString("E2EEAlgorithm"))
        assertEquals(false, setup.format.getBoolean("enableCompression"))
        assertEquals(1, setup.format.getInt("idDerivationVersion"))
        assertEquals("fixture-id-key", setup.format.getString("idDerivationKey"))
        assertEquals(1, setup.format.getInt("pathNormalizationVersion"))
        assertEquals(false, setup.format.has("couchDB_PASSWORD"))
    }

    @Test
    fun rejectsWrongPassphraseAndExpiredWindow() {
        assertThrows(SetupException::class.java) {
            openSetupUri(prefix + persistent, passphrase.trimEnd()) { currentWindow }
        }
        assertThrows(SetupException::class.java) {
            openSetupUri(prefix + ephemeral, passphrase) { currentWindow + 604_800_000 }
        }
    }

    @Test
    fun rejectsWindowRolloverDuringDecryption() {
        var now = currentWindow
        assertThrows(SetupException::class.java) {
            openSetupUri(prefix + ephemeral, passphrase) { now.also { now += 604_800_000 } }
        }
    }
}
