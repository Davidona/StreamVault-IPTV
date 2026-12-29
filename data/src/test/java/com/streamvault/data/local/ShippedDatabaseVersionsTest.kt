package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * Every Room version that ever reached users (from the git release tags, `git show
 * <tag>:data/.../StreamVaultDatabase.kt`) must have a committed schema export whose identity hash
 * equals the one that shipped, and a contiguous production migration path to the current version.
 */
class ShippedDatabaseVersionsTest {
    @Test
    fun `every shipped database version has an export and a path to current`() {
        val exported = ExportedSchemas.exportedVersions().toSet()
        val starts = StreamVaultDatabaseMigrationRegistry.all.associateBy { it.startVersion }

        SHIPPED_IDENTITY_HASHES.forEach { (version, hash) ->
            assertWithMessage("schema export for shipped v$version").that(exported).contains(version)
            assertWithMessage("identity hash of shipped v$version")
                .that(ExportedSchemas.load(version).identityHash).isEqualTo(hash)
            var current = version
            while (current < STREAM_VAULT_DATABASE_VERSION) {
                val migration = starts[current]
                assertWithMessage("migration starting at v$current on the path from shipped v$version")
                    .that(migration).isNotNull()
                current = migration!!.endVersion
            }
            assertThat(current).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
        }
    }

    @Test
    fun `only v2 is missing from the exported history`() {
        val missing = (1 until STREAM_VAULT_DATABASE_VERSION).toSet() - ExportedSchemas.exportedVersions().toSet()
        assertThat(missing).containsExactly(2)
    }

    private companion object {
        /**
         * DB version -> identity hash at the first release tag that shipped it (from
         * `git show <tag>:data/schemas/...`): master-build-7 v26, v1.0.1 v27, v1.0.2 v28,
         * v1.0.3 v30, v1.0.5 v38, v1.0.7 v39, v1.0.8 v40, v1.0.9 v44, v1.0.10 v52, v1.0.12 v57,
         * v1.0.13 v60, v1.0.15 v61, v1.0.16 v62, v1.0.16-beta.000036.01 v76, v1.0.17 v77,
         * v1.0.18 v78, v1.2.0 v87, v1.2.2-beta.000090.01 v88, v1.2.3 v90, v1.2.4 v91,
         * v1.2.5 and v1.2.6 v93, v1.2.7 and v1.2.8 v97, v1.3.0 betas v106.
         * A changed export for a shipped version means devices in the field no longer match what the migrations are tested against.
         */
        val SHIPPED_IDENTITY_HASHES: Map<Int, String> = mapOf(
            26 to "4276e357fccac0838db903507806b989",
            27 to "e20755f02807fe36c153bebda1644630",
            28 to "fd8d94065bb029a29761e1f4b77dbaf8",
            30 to "99a7744979c5d40a2ec99bb2a67eeb3c",
            38 to "169d96c0c53479ea0410496874769635",
            39 to "bf7bd0c2c84cf26f5990eaaf01e6cac8",
            40 to "bf7bd0c2c84cf26f5990eaaf01e6cac8",
            44 to "73adc609a133e7adfc18b554b1a8fd81",
            52 to "5f094fbe704a1bc0fa682a2abf06606b",
            57 to "263f5af1a5bc644164116fd9e1079dc9",
            60 to "6ceb0a92d6703d07d423eeb4b586a3ba",
            61 to "edf501986892b75630f4c6c292fe89e5",
            62 to "d264bd271c35afee323d4f3a16f64b0e",
            76 to "f07479b71082d5112b7a7ea89a69720d",
            77 to "1a6647887571bedb511009682c1b4129",
            78 to "d0e1080c8d84a8e5f61423da44d23abb",
            87 to "5f52a8b352fe71bafd69716f78e328b3",
            88 to "614e8780e2c85edbe8495bdc9fc1d347",
            90 to "784a23e07a41e42401481f91f71ac763",
            91 to "fa34cdb475a53bd1a49cce953fa2a351",
            93 to "176d6b012032e697a4d828bf5276fde9",
            97 to "cdf42e304fb1370955c62f8defded8a9",
            106 to "e9374a786535f8b82c713bd1a88007c4"
        )
    }
}
