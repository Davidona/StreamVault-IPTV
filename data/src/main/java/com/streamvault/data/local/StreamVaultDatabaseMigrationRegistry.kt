package com.streamvault.data.local

import androidx.room.migration.Migration

/**
 * The single migration topology consumed by production. Definitions are grouped into auditable
 * version-era files; this registry verifies that no adjacent release hop is missing or duplicated.
 */
object StreamVaultDatabaseMigrationRegistry {
    const val CURRENT_VERSION = STREAM_VAULT_DATABASE_VERSION

    val v1To24: List<Migration> = LegacyMigrationsV1To24.all
    val v24To49: List<Migration> = LegacyMigrationsV24To49.all
    val v49To75: List<Migration> = FeatureMigrationsV49To75.all
    val v75To76: List<Migration> = listOf(FeatureMigrationsV75To76.MIGRATION_75_76)
    val v76To77: List<Migration> = listOf(FeatureMigrationsV76To77.MIGRATION_76_77)
    val v77To78: List<Migration> = listOf(FeatureMigrationsV77To78.MIGRATION_77_78)
    val v78To79: List<Migration> = listOf(FeatureMigrationsV78To79.MIGRATION_78_79)
    val v79To80: List<Migration> = listOf(FeatureMigrationsV79To80.MIGRATION_79_80)
    val v80To81: List<Migration> = listOf(FeatureMigrationsV80To81.MIGRATION_80_81)
    val v81To82: List<Migration> = listOf(FeatureMigrationsV81To82.MIGRATION_81_82)
    val v82To83: List<Migration> = listOf(FeatureMigrationsV82To83.MIGRATION_82_83)
    val v83To84: List<Migration> = listOf(FeatureMigrationsV83To84.MIGRATION_83_84)
    val v84To85: List<Migration> = listOf(FeatureMigrationsV84To85.MIGRATION_84_85)
    val v85To86: List<Migration> = listOf(FeatureMigrationsV85To86.MIGRATION_85_86)
    val v86To87: List<Migration> = listOf(FeatureMigrationsV86To87.MIGRATION_86_87)
    val v87To88: List<Migration> = listOf(FeatureMigrationsV87To88.MIGRATION_87_88)
    val v88To89: List<Migration> = listOf(FeatureMigrationsV88To89.MIGRATION_88_89)
    val v89To90: List<Migration> = listOf(FeatureMigrationsV89To90.MIGRATION_89_90)
    val v90To91: List<Migration> = listOf(FeatureMigrationsV90To91.MIGRATION_90_91)
    val v91To92: List<Migration> = listOf(FeatureMigrationsV91To92.MIGRATION_91_92)
    val v92To93: List<Migration> = listOf(FeatureMigrationsV92To93.MIGRATION_92_93)
    val v93To94: List<Migration> = listOf(FeatureMigrationsV93To94.MIGRATION_93_94)
    val v94To95: List<Migration> = listOf(FeatureMigrationsV94To95.MIGRATION_94_95)
    val v95To96: List<Migration> = listOf(FeatureMigrationsV95To96.MIGRATION_95_96)
    val v96To97: List<Migration> = listOf(FeatureMigrationsV96To97.MIGRATION_96_97)
    val v97To98: List<Migration> = listOf(FeatureMigrationsV97To98.MIGRATION_97_98)
    val v98To99: List<Migration> = listOf(FeatureMigrationsV98To99.MIGRATION_98_99)
    val v99To100: List<Migration> = listOf(FeatureMigrationsV99To100.MIGRATION_99_100)
    val v100To101: List<Migration> = listOf(FeatureMigrationsV100To101.MIGRATION_100_101)
    val v101To102: List<Migration> = listOf(FeatureMigrationsV101To102.MIGRATION_101_102)
    val v102To103: List<Migration> = listOf(FeatureMigrationsV102To103.MIGRATION_102_103)
    val v103To104: List<Migration> = listOf(FeatureMigrationsV103To104.MIGRATION_103_104)
    val v104To105: List<Migration> = listOf(FeatureMigrationsV104To105.MIGRATION_104_105)
    val v105To106: List<Migration> = listOf(FeatureMigrationsV105To106.MIGRATION_105_106)
    val v106To107: List<Migration> = listOf(FeatureMigrationsV106To107.MIGRATION_106_107)
    val v107To108: List<Migration> = listOf(FeatureMigrationsV107To108.MIGRATION_107_108)
    val v108To109: List<Migration> = listOf(FeatureMigrationsV108To109.MIGRATION_108_109)
    val all: List<Migration> = (
        v1To24 + v24To49 + v49To75 + v75To76 + v76To77 + v77To78 + v78To79 + v79To80 +
            v80To81 + v81To82 + v82To83 + v83To84 + v84To85 + v85To86 + v86To87 + v87To88 +
            v88To89 + v89To90 + v90To91 + v91To92 + v92To93 + v93To94 + v94To95 + v95To96 + v96To97 + v97To98 + v98To99 +
            v99To100 + v100To101 + v101To102 + v102To103 + v103To104 + v104To105 + v105To106 + v106To107 +
            v107To108 + v108To109
        ).also(::validate)

    private fun validate(migrations: List<Migration>) {
        require(migrations.map { it.startVersion }.distinct().size == migrations.size) {
            "Duplicate Room migration start version"
        }
        val expected = 1 until CURRENT_VERSION
        require(migrations.map { it.startVersion }.toSet() == expected.toSet()) {
            "Room migration registry is incomplete: expected versions $expected"
        }
        require(migrations.all { it.endVersion == it.startVersion + 1 }) {
            "Room migration registry must contain adjacent migrations only"
        }
        require(migrations.zipWithNext().all { (current, next) ->
            current.endVersion == next.startVersion
        }) {
            "Room migration registry is not ordered as one contiguous chain"
        }
    }
}
