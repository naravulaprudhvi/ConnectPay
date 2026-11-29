package com.connectpay.app.core.firebase

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.functions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.messaging
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.storage

/**
 * Single access point for Firebase services.
 *
 * Without google-services.json, Firebase never initialises. [isConfigured] is false and
 * touching any service below would throw IllegalStateException, so ALWAYS check
 * [isConfigured] first (the splash flow does this).
 */
class FirebaseProvider(private val context: Context) {

    val isConfigured: Boolean
        get() = FirebaseApp.getApps(context).isNotEmpty()

    val auth: FirebaseAuth get() = Firebase.auth
    val firestore: FirebaseFirestore get() = Firebase.firestore
    val storage: FirebaseStorage get() = Firebase.storage
    val functions: FirebaseFunctions get() = Firebase.functions
    val messaging: FirebaseMessaging get() = Firebase.messaging
}
