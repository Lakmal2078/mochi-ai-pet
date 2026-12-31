package com.mochipet.firebase

import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.firestore
import com.mochipet.model.ChatMessage
import com.mochipet.model.PetMemory
import com.mochipet.model.PetState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

data class FirebaseSyncSnapshot(
    val state: PetState?,
    val messages: List<ChatMessage>,
    val memories: List<PetMemory>,
)

/**
 * Cloud Firestore (Standard edition) repository for Mochi AI Pet.
 * All documents live strictly under `users/{uid}` to enforce per-user ownership in Security Rules.
 */
class FirestoreRepository(
    private val db: FirebaseFirestore = Firebase.firestore,
) {
    private fun userDoc(uid: String) = db.collection("users").document(uid)
    private fun petStateDoc(uid: String) = userDoc(uid).collection("pet").document("state")
    private fun messagesCol(uid: String) = userDoc(uid).collection("messages")
    private fun memoriesCol(uid: String) = userDoc(uid).collection("memories")

    suspend fun ensureUserProfile(user: AuthUser): Result<Unit> = runCatching {
        val docRef = userDoc(user.uid)
        val existing = docRef.get().await()
        val cleanEmail = user.email?.trim()?.take(254)?.ifBlank { null }
        val cleanDisplayName = user.displayName?.trim()?.take(80)?.ifBlank { null }

        if (!existing.exists()) {
            val payload = mutableMapOf<String, Any>(
                "uid" to user.uid,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (cleanEmail != null) payload["email"] = cleanEmail
            if (cleanDisplayName != null) payload["displayName"] = cleanDisplayName
            docRef.set(payload).await()
        } else {
            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (cleanEmail != null) updates["email"] = cleanEmail
            if (cleanDisplayName != null) updates["displayName"] = cleanDisplayName
            docRef.update(updates).await()
        }
        Unit
    }

    suspend fun pushPetState(uid: String, state: PetState): Result<Unit> = runCatching {
        petStateDoc(uid).set(FirestoreCodec.toPetStateMap(state)).await()
        Unit
    }

    suspend fun fetchPetState(uid: String): Result<PetState?> = runCatching {
        val snap = petStateDoc(uid).get().await()
        if (!snap.exists()) return@runCatching null
        val data = snap.data ?: return@runCatching null
        FirestoreCodec.fromPetStateMap(data)
    }

    fun observePetState(uid: String): Flow<PetState?> = callbackFlow {
        val reg = petStateDoc(uid).addSnapshotListener { snap, error ->
            if (error != null) return@addSnapshotListener
            val data = snap?.data
            trySend(if (snap != null && snap.exists() && data != null) FirestoreCodec.fromPetStateMap(data) else null)
        }
        awaitClose { reg.remove() }
    }

    suspend fun saveMessage(uid: String, message: ChatMessage): Result<Unit> = runCatching {
        val payload = FirestoreCodec.toChatMessageMap(message)
        val docId = payload["id"] as String
        messagesCol(uid).document(docId).set(payload).await()
        Unit
    }

    suspend fun saveMessagesBatch(uid: String, messages: List<ChatMessage>): Result<Unit> = runCatching {
        if (messages.isEmpty()) return@runCatching Unit
        messages.distinctBy { it.id }.takeLast(100).chunked(50).forEach { chunk ->
            val batch = db.batch()
            for (msg in chunk) {
                val payload = FirestoreCodec.toChatMessageMap(msg)
                val docId = payload["id"] as String
                batch.set(messagesCol(uid).document(docId), payload)
            }
            batch.commit().await()
        }
        Unit
    }

    suspend fun fetchMessages(
        uid: String,
        since: Long = 0L,
        limit: Long = 150L,
    ): Result<List<ChatMessage>> = runCatching {
        val baseQuery = messagesCol(uid).orderBy("createdAt", Query.Direction.ASCENDING)
        val query = if (since > 0L) {
            baseQuery.whereGreaterThan("createdAt", since).limit(limit)
        } else {
            baseQuery.limitToLast(limit)
        }
        val snapshot = query.get().await()
        snapshot.documents.mapNotNull { doc ->
            val data = doc.data ?: return@mapNotNull null
            FirestoreCodec.fromChatMessageMap(doc.id, data)
        }
    }

    suspend fun saveMemory(uid: String, memory: PetMemory): Result<Unit> = runCatching {
        val payload = FirestoreCodec.toPetMemoryMap(memory)
        val docId = payload["id"] as String
        memoriesCol(uid).document(docId).set(payload).await()
        Unit
    }

    suspend fun deleteMemory(uid: String, memoryId: String): Result<Unit> = runCatching {
        memoriesCol(uid).document(memoryId).delete().await()
        Unit
    }

    suspend fun fetchMemories(uid: String, limit: Long = 50L): Result<List<PetMemory>> = runCatching {
        val snapshot = memoriesCol(uid)
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .limit(limit)
            .get()
            .await()
        snapshot.documents.mapNotNull { doc ->
            val data = doc.data ?: return@mapNotNull null
            FirestoreCodec.fromPetMemoryMap(doc.id, data)
        }
    }

    suspend fun pullFullSnapshot(uid: String, since: Long = 0L): Result<FirebaseSyncSnapshot> = runCatching {
        val state = fetchPetState(uid).getOrThrow()
        val messages = fetchMessages(uid, since = since).getOrThrow()
        val memories = fetchMemories(uid).getOrThrow()
        FirebaseSyncSnapshot(state = state, messages = messages, memories = memories)
    }
}
