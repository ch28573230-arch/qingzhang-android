package com.qingzhang.ledger.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.qingzhang.ledger.model.AccountEntity
import com.qingzhang.ledger.model.CaptureLogEntity
import com.qingzhang.ledger.model.CustomRuleEntity
import com.qingzhang.ledger.model.DiscoveredAppEntity
import com.qingzhang.ledger.model.TransactionEntity

class LedgerDatabaseHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "qingzhang_ledger.db"
        private const val DB_VERSION = 3
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE accounts (
                id TEXT PRIMARY KEY,
                channel TEXT NOT NULL,
                name TEXT NOT NULL,
                sub_label TEXT NOT NULL,
                balance REAL NOT NULL,
                is_credit INTEGER NOT NULL DEFAULT 0,
                card_last4 TEXT NOT NULL DEFAULT '',
                auto_linked INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE transactions (
                id TEXT PRIMARY KEY,
                type TEXT NOT NULL,
                amount REAL NOT NULL,
                category_id TEXT NOT NULL,
                app_id TEXT NOT NULL,
                app_name TEXT NOT NULL,
                app_bg_hex INTEGER NOT NULL,
                app_fg_hex INTEGER NOT NULL,
                account_id TEXT NOT NULL,
                to_account_id TEXT,
                date TEXT NOT NULL,
                time TEXT NOT NULL,
                merchant TEXT NOT NULL,
                note TEXT NOT NULL,
                source TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_tx_date ON transactions(date DESC, time DESC)")
        db.execSQL(
            """
            CREATE TABLE capture_logs (
                id TEXT PRIMARY KEY,
                time TEXT NOT NULL,
                app_id TEXT NOT NULL,
                app_name TEXT NOT NULL,
                app_bg_hex INTEGER NOT NULL,
                app_fg_hex INTEGER NOT NULL,
                type TEXT NOT NULL,
                amount REAL NOT NULL,
                category_id TEXT NOT NULL,
                account_name TEXT NOT NULL,
                raw_text TEXT NOT NULL,
                reason TEXT NOT NULL,
                tx_id TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE custom_rules (
                id TEXT PRIMARY KEY,
                keyword TEXT NOT NULL,
                type TEXT NOT NULL,
                category_id TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE discovered_apps (
                id TEXT PRIMARY KEY,
                package_name TEXT NOT NULL,
                app_name TEXT NOT NULL,
                short_label TEXT NOT NULL,
                bg_hex INTEGER NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )
        createRawSignalsTable(db)
        createDedupTable(db)
    }

    private fun createRawSignalsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS raw_signals (
                id TEXT PRIMARY KEY,
                time TEXT NOT NULL,
                source TEXT NOT NULL,
                app_label TEXT NOT NULL,
                preview TEXT NOT NULL,
                status TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createDedupTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS dedup_records (
                fingerprint TEXT PRIMARY KEY,
                tx_id TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createRawSignalsTable(db)
        }
        if (oldVersion < 3) {
            createDedupTable(db)
        }
    }

    fun getAllAccounts(): List<AccountEntity> {
        val list = mutableListOf<AccountEntity>()
        readableDatabase.rawQuery("SELECT * FROM accounts", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    AccountEntity(
                        id = c.getString(0),
                        channel = c.getString(1),
                        name = c.getString(2),
                        subLabel = c.getString(3),
                        balance = c.getDouble(4),
                        isCredit = c.getInt(5) == 1,
                        cardLast4 = c.getString(6),
                        autoLinked = c.getInt(7) == 1
                    )
                )
            }
        }
        return list
    }

    fun upsertAccount(acc: AccountEntity) {
        val cv = ContentValues().apply {
            put("id", acc.id)
            put("channel", acc.channel)
            put("name", acc.name)
            put("sub_label", acc.subLabel)
            put("balance", acc.balance)
            put("is_credit", if (acc.isCredit) 1 else 0)
            put("card_last4", acc.cardLast4)
            put("auto_linked", if (acc.autoLinked) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("accounts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteAccount(id: String) {
        writableDatabase.delete("accounts", "id = ?", arrayOf(id))
    }

    fun getAllTransactions(): List<TransactionEntity> {
        val list = mutableListOf<TransactionEntity>()
        readableDatabase.rawQuery(
            "SELECT * FROM transactions ORDER BY date DESC, time DESC, created_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TransactionEntity(
                        id = c.getString(0),
                        type = c.getString(1),
                        amount = c.getDouble(2),
                        categoryId = c.getString(3),
                        appId = c.getString(4),
                        appName = c.getString(5),
                        appBgHex = c.getLong(6),
                        appFgHex = c.getLong(7),
                        accountId = c.getString(8),
                        toAccountId = if (c.isNull(9)) null else c.getString(9),
                        date = c.getString(10),
                        time = c.getString(11),
                        merchant = c.getString(12),
                        note = c.getString(13),
                        source = c.getString(14),
                        createdAt = c.getLong(15)
                    )
                )
            }
        }
        return list
    }

    fun upsertTransaction(tx: TransactionEntity) {
        val cv = ContentValues().apply {
            put("id", tx.id)
            put("type", tx.type)
            put("amount", tx.amount)
            put("category_id", tx.categoryId)
            put("app_id", tx.appId)
            put("app_name", tx.appName)
            put("app_bg_hex", tx.appBgHex)
            put("app_fg_hex", tx.appFgHex)
            put("account_id", tx.accountId)
            put("to_account_id", tx.toAccountId)
            put("date", tx.date)
            put("time", tx.time)
            put("merchant", tx.merchant)
            put("note", tx.note)
            put("source", tx.source)
            put("created_at", tx.createdAt)
        }
        writableDatabase.insertWithOnConflict("transactions", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteTransaction(id: String) {
        writableDatabase.delete("transactions", "id = ?", arrayOf(id))
    }

    fun getAllLogs(): List<CaptureLogEntity> {
        val list = mutableListOf<CaptureLogEntity>()
        readableDatabase.rawQuery("SELECT * FROM capture_logs ORDER BY rowid DESC LIMIT 40", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CaptureLogEntity(
                        id = c.getString(0),
                        time = c.getString(1),
                        appId = c.getString(2),
                        appName = c.getString(3),
                        appBgHex = c.getLong(4),
                        appFgHex = c.getLong(5),
                        type = c.getString(6),
                        amount = c.getDouble(7),
                        categoryId = c.getString(8),
                        accountName = c.getString(9),
                        rawText = c.getString(10),
                        reason = c.getString(11),
                        txId = if (c.isNull(12)) null else c.getString(12)
                    )
                )
            }
        }
        return list
    }

    fun insertLog(log: CaptureLogEntity) {
        val cv = ContentValues().apply {
            put("id", log.id)
            put("time", log.time)
            put("app_id", log.appId)
            put("app_name", log.appName)
            put("app_bg_hex", log.appBgHex)
            put("app_fg_hex", log.appFgHex)
            put("type", log.type)
            put("amount", log.amount)
            put("category_id", log.categoryId)
            put("account_name", log.accountName)
            put("raw_text", log.rawText)
            put("reason", log.reason)
            put("tx_id", log.txId)
        }
        writableDatabase.insertWithOnConflict("capture_logs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getRecentRawSignals(): List<RawSignalEvent> {
        val list = mutableListOf<RawSignalEvent>()
        readableDatabase.rawQuery("SELECT id, time, source, app_label, preview, status FROM raw_signals ORDER BY rowid DESC LIMIT 25", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    RawSignalEvent(
                        id = c.getString(0),
                        time = c.getString(1),
                        source = c.getString(2),
                        appLabel = c.getString(3),
                        preview = c.getString(4),
                        status = c.getString(5)
                    )
                )
            }
        }
        return list
    }

    fun insertRawSignal(ev: RawSignalEvent) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("id", ev.id)
            put("time", ev.time)
            put("source", ev.source)
            put("app_label", ev.appLabel)
            put("preview", ev.preview)
            put("status", ev.status)
        }
        db.insertWithOnConflict("raw_signals", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.execSQL("DELETE FROM raw_signals WHERE rowid NOT IN (SELECT rowid FROM raw_signals ORDER BY rowid DESC LIMIT 30)")
    }

    fun getAllCustomRules(): List<CustomRuleEntity> {
        val list = mutableListOf<CustomRuleEntity>()
        readableDatabase.rawQuery("SELECT * FROM custom_rules ORDER BY rowid DESC", null).use { c ->
            while (c.moveToNext()) {
                list.add(CustomRuleEntity(c.getString(0), c.getString(1), c.getString(2), c.getString(3)))
            }
        }
        return list
    }

    fun upsertRule(rule: CustomRuleEntity) {
        val cv = ContentValues().apply {
            put("id", rule.id)
            put("keyword", rule.keyword)
            put("type", rule.type)
            put("category_id", rule.categoryId)
        }
        writableDatabase.insertWithOnConflict("custom_rules", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteRule(id: String) {
        writableDatabase.delete("custom_rules", "id = ?", arrayOf(id))
    }

    fun getAllDiscoveredApps(): List<DiscoveredAppEntity> {
        val list = mutableListOf<DiscoveredAppEntity>()
        readableDatabase.rawQuery("SELECT * FROM discovered_apps ORDER BY rowid DESC", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    DiscoveredAppEntity(
                        id = c.getString(0),
                        packageName = c.getString(1),
                        appName = c.getString(2),
                        shortLabel = c.getString(3),
                        bgHex = c.getLong(4),
                        enabled = c.getInt(5) == 1
                    )
                )
            }
        }
        return list
    }

    fun upsertDiscoveredApp(app: DiscoveredAppEntity) {
        val cv = ContentValues().apply {
            put("id", app.id)
            put("package_name", app.packageName)
            put("app_name", app.appName)
            put("short_label", app.shortLabel)
            put("bg_hex", app.bgHex)
            put("enabled", if (app.enabled) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("discovered_apps", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun hasDedupFingerprint(fingerprint: String, maxAgeMs: Long? = null): Boolean {
        val now = System.currentTimeMillis()
        readableDatabase.rawQuery(
            "SELECT created_at FROM dedup_records WHERE fingerprint = ? LIMIT 1",
            arrayOf(fingerprint)
        ).use { c ->
            if (!c.moveToFirst()) return false
            if (maxAgeMs == null) return true
            val ts = c.getLong(0)
            return (now - ts) <= maxAgeMs
        }
    }

    fun insertDedupFingerprint(fingerprint: String, txId: String) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("fingerprint", fingerprint)
            put("tx_id", txId)
            put("created_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("dedup_records", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        // Keep dedup table tidy (latest 500 entries)
        db.execSQL("DELETE FROM dedup_records WHERE rowid NOT IN (SELECT rowid FROM dedup_records ORDER BY rowid DESC LIMIT 500)")
    }

    fun clearAllTables() {
        val db = writableDatabase
        db.delete("accounts", null, null)
        db.delete("transactions", null, null)
        db.delete("capture_logs", null, null)
        db.delete("custom_rules", null, null)
        db.delete("discovered_apps", null, null)
        db.delete("raw_signals", null, null)
        db.delete("dedup_records", null, null)
    }
}
