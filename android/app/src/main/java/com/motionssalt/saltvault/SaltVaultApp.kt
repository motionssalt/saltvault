package com.motionssalt.saltvault

import android.app.Application
import com.motionssalt.saltvault.core.SecureStore
import com.motionssalt.saltvault.core.WorkerApiClient
import com.motionssalt.saltvault.core.telegram.TdLibClient
import com.motionssalt.saltvault.core.transfer.TransferCoordinator

class SaltVaultApp : Application() {
    lateinit var store: SecureStore
        private set
    lateinit var workerApi: WorkerApiClient
        private set
    lateinit var tdLib: TdLibClient
        private set
    lateinit var transfers: TransferCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        store = SecureStore(this)
        workerApi = WorkerApiClient(store)
        tdLib = TdLibClient(this, store)
        transfers = TransferCoordinator(this, store, tdLib)
    }
}
