package com.onsite.app.core

import android.content.Context
import com.onsite.app.data.local.OnSiteDatabase
import com.onsite.app.data.remote.FirebaseProvider
import com.onsite.app.data.remote.OwnerRepository
import com.onsite.app.data.remote.WorkerRepository

/** Tiny manual DI container; initialised once from [com.onsite.app.OnSiteApp]. */
object AppGraph {
    lateinit var appContext: Context; private set
    val db: OnSiteDatabase by lazy { OnSiteDatabase.build(appContext) }
    val prefs: SecurePrefs by lazy { SecurePrefs(appContext) }
    val ownerRepository: OwnerRepository by lazy { OwnerRepository(appContext, db, prefs) }
    val workerRepository: WorkerRepository by lazy { WorkerRepository(appContext, db, prefs) }

    fun init(context: Context) {
        appContext = context.applicationContext
        FirebaseProvider.init(appContext)
    }
}
