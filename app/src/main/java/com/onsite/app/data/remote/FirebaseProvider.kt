package com.onsite.app.data.remote

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.firestore.FirebaseFirestore
import com.onsite.app.BuildConfig

/**
 * Firebase is optional at build time: without app/google-services.json the
 * app still runs (demo mode / local-only) instead of crashing on first use.
 */
object FirebaseProvider {
    @Volatile var available: Boolean = false
        private set

    fun init(context: Context) {
        available = try {
            if (!BuildConfig.FIREBASE_CONFIGURED) false
            else FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null
        } catch (e: Exception) {
            Log.e("OnSite", "Firebase init failed", e)
            false
        }
    }

    fun auth(): FirebaseAuth? = if (available) FirebaseAuth.getInstance() else null
    fun db(): FirebaseFirestore? = if (available) FirebaseFirestore.getInstance() else null
    fun crashlytics(): FirebaseCrashlytics? = if (available) runCatching { FirebaseCrashlytics.getInstance() }.getOrNull() else null

    fun requireDb(): FirebaseFirestore = db() ?: throw FirebaseNotConfigured()
    fun requireAuth(): FirebaseAuth = auth() ?: throw FirebaseNotConfigured()
}

class FirebaseNotConfigured : IllegalStateException(
    "Firebase is not configured. Add app/google-services.json and rebuild."
)
