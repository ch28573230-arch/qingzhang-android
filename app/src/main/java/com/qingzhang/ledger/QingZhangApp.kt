package com.qingzhang.ledger

import android.app.Application
import com.qingzhang.ledger.data.LedgerRepository

class QingZhangApp : Application() {
    lateinit var repository: LedgerRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = LedgerRepository(applicationContext)
    }

    companion object {
        @Volatile
        private var instance: QingZhangApp? = null

        fun getRepository(context: android.content.Context): LedgerRepository {
            return instance?.repository ?: (context.applicationContext as? QingZhangApp)?.repository
                ?: LedgerRepository(context.applicationContext)
        }
    }
}
