package com.jg.childmomentsnap.core.data.cloud

import com.jg.childmomentsnap.core.data.photo.ShareableJpeg
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.FamilyInvite
import com.jg.childmomentsnap.core.model.FamilyMember
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.model.SyncState
import java.time.LocalDate
import javax.inject.Inject
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.optional(key: String): String? = if (isNull(key)) null else getString(key)
private fun <T> JSONArray.objects(map: (JSONObject) -> T) = List(length()) { map(getJSONObject(it)) }

internal fun parseFamily(data: JSONObject): FamilyState {
    val familyId = data.optional("family_id")
    val joinStatus = data.optional("join_status")
    return FamilyState(
        configured = true,
        userId = data.getString("user_id"),
        name = data.optJSONObject("profile")?.optional("display_name"),
        familyId = familyId,
        role = data.optional("role"),
        scopeVersion = data.getLong("scope_version"),
        diaryCount = data.getInt("diary_count"),
        children = data.getJSONArray("children").objects {
            JournalChild(it.getString("id"), it.getString("nickname"), familyId)
        },
        members = data.getJSONArray("members").objects {
            FamilyMember(it.getString("id"), it.getString("display_name"), it.getString("role"), it.getBoolean("blocked"))
        },
        invites = data.getJSONArray("invites").objects {
            FamilyInvite(it.getString("id"), it.getString("role"), it.getString("status"),
                it.optional("display_name"), it.getString("expires_at"))
        },
        pendingTransferTo = data.optional("pending_transfer_to"),
        joinStatus = joinStatus,
        joinReference = if (familyId == null && joinStatus == "accepted") data.optional("join_reference") else null,
        online = true
    )
}

internal class FamilyRemote @Inject constructor(
    private val cloud: MomentsCloud,
    private val jpeg: ShareableJpeg
) {
    val configured: Boolean get() = cloud.settings.enabled

    suspend fun sessionOwner(): String? = if (configured) cloud.currentUser() else null
    suspend fun offlineAccount() = if (configured) cloud.offlineAccount() else FamilyState()
    suspend fun forgetSession() = cloud.logout(remote = false)
    suspend fun rememberAccess(state: FamilyState) = cloud.rememberAccess(state)

    suspend fun state(): FamilyState {
        val user = if (configured) cloud.currentUser() else null
        if (user == null) return FamilyState(configured)
        val result = parseFamily(JSONObject(cloud.rpc(user, "family_state")))
        check(result.userId == user)
        return result
    }

    suspend fun deletionReceived(receipt: String) = cloud.deletionReceived(receipt)

    suspend fun requestDeletion(snapshot: FamilyState, close: Boolean, receipt: String) {
        val input = JSONObject().put("p_family_id", snapshot.familyId ?: JSONObject.NULL)
            .put("p_scope_version", snapshot.scopeVersion).put("p_confirm", true)
            .put("p_close", close).put("p_receipt", receipt)
        val reply = cloud.rpc(requireNotNull(snapshot.userId), "family_request_deletion", input)
        check(JSONObject(reply).getString("status") == "requested")
    }

    suspend fun perform(snapshot: FamilyState, action: FamilyAction): FamilyState {
        suspend fun rpc(name: String, vararg params: Pair<String, Any?>): JSONObject {
            val input = JSONObject()
            if (name in setOf("add_child", "invite", "member", "transfer", "accept_transfer", "leave")) {
                input.put("p_family_id", snapshot.familyId ?: JSONObject.NULL)
                input.put("p_scope_version", snapshot.scopeVersion)
            }
            params.forEach { (key, value) -> input.put("p_$key", value ?: JSONObject.NULL) }
            return JSONObject(cloud.rpc(requireNotNull(snapshot.userId), "family_$name", input))
        }
        when (action) {
            is FamilyAction.Login -> {
                return cloud.login(action.email, action.password, action.create)
            }
            FamilyAction.Logout -> cloud.logout()
            FamilyAction.Refresh -> Unit
            FamilyAction.ClearCode -> return snapshot.copy(inviteCode = null)
            is FamilyAction.Register -> rpc("register", "display_name" to action.name.trim(),
                "adult" to action.adult, "terms" to action.terms)
            is FamilyAction.Create -> rpc("create", "nicknames" to JSONArray(action.nicknames))
            is FamilyAction.AddChild -> rpc("add_child", "nickname" to action.nickname.trim())
            is FamilyAction.Invite -> {
                val code = rpc("invite", "role" to action.role)
                return state().copy(inviteCode = code.getString("code"))
            }
            is FamilyAction.Accept -> rpc("accept", "code" to action.code.trim())
            is FamilyAction.Approve -> rpc("approve", "invite_id" to action.inviteId,
                "scope_version" to snapshot.scopeVersion)
            is FamilyAction.Cancel -> rpc("cancel", "invite_id" to action.inviteId)
            is FamilyAction.Member -> rpc("member", "user_id" to action.id, "role" to action.role)
            is FamilyAction.Transfer -> rpc("transfer", "user_id" to action.id)
            FamilyAction.AcceptTransfer -> rpc("accept_transfer")
            is FamilyAction.Leave -> rpc("leave", "close" to action.close)
            is FamilyAction.DeleteAccount -> error("Deletion requires a durable receipt")
            is FamilyAction.Block -> rpc("block", "user_id" to action.id, "blocked" to action.blocked)
            is FamilyAction.Report -> rpc("report", "user_id" to action.userId,
                "id" to action.entryId, "reason" to action.reason)
        }
        return state()
    }

    suspend fun entries(family: FamilyState): List<JournalMoment> {
        val id = family.familyId ?: return emptyList()
        val user = requireNotNull(family.userId)
        val result = cloud.rpc(user, "family_diaries", JSONObject().put("p_family_id", id))
        return JSONArray(result).objects { row ->
            val children = row.getJSONArray("child_ids")
            val childIds = List(children.length()) { children.getString(it) }
            val key = row.getString("id")
            val author = row.getString("author_id")
            JournalMoment(
                key = key, stableId = key, authorId = author, familyId = id,
                date = LocalDate.parse(row.getString("recorded_on")),
                createdAtMillis = row.getLong("created_at_millis"), text = row.getString("content"),
                photo = row.optional("photo_path")?.let { "family:$it" }.orEmpty(),
                serverPhoto = row.optional("photo_path"),
                children = family.children.filter { it.id in childIds },
                author = row.getString("author_name"), visibility = "가족",
                hidden = row.getBoolean("hidden"), canEdit = family.canWrite && author == user,
                sync = SyncState.SHARED, remoteRevision = row.getLong("revision")
            )
        }
    }

    suspend fun bytes(user: String, source: String): ByteArray {
        require(source.startsWith("family:"))
        return cloud.photo(user, source.removePrefix("family:"))
    }

    suspend fun hide(user: String, id: String, hidden: Boolean) {
        cloud.rpc(user, "family_hide", JSONObject().put("p_id", id).put("p_hidden", hidden))
    }

    suspend fun send(entry: JournalMoment, family: FamilyState): Long {
        val user = requireNotNull(family.userId)
        val id = requireNotNull(entry.stableId)
        val fid = requireNotNull(family.familyId)
        check(entry.familyId == fid && entry.authorId == user && family.canWrite && family.online)
        val request = requestId(entry)
        if (entry.sync == SyncState.WITHDRAW_PENDING && entry.remoteRevision == null) {
            val args = JSONObject().put("p_family_id", fid).put("p_id", id).put("p_request_id", request)
            val result = JSONObject(cloud.rpc(user, "family_withdraw", args))
            check(result.getString("id") == id && result.getBoolean("deleted"))
            return result.getLong("revision")
        }
        val deleting = entry.sync in setOf(
            SyncState.DELETE_PENDING, SyncState.PRIVATE_PENDING, SyncState.WITHDRAW_PENDING
        )
        val input = JSONObject().put("p_family_id", fid).put("p_id", id).put("p_request_id", request)
            .put("p_revision", entry.remoteRevision ?: 0)
        if (!deleting) {
            check(entry.sync == SyncState.EDIT_PENDING || entry.sync == SyncState.SHARE_UNCERTAIN)
            require(entry.children.isNotEmpty() && entry.children.all { c -> family.children.any { it.id == c.id } })
            val path = entry.sharedPhotoPath()
            if (path != null && entry.serverPhoto == null) {
                cloud.upload(user, path, jpeg.encode(entry.photo, forAi = false))
            }
            input.put("p_scope_version", family.scopeVersion).put("p_recorded_on", entry.date.toString())
                .put("p_created_at_millis", requireNotNull(entry.createdAtMillis))
                .put("p_content", entry.text).put("p_child_ids", JSONArray(entry.children.map { it.id }))
                .put("p_photo_path", path ?: JSONObject.NULL)
        }
        val reply = JSONObject(cloud.rpc(user, if (deleting) "family_delete" else "family_save", input))
        check(reply.getString("id") == id && reply.getBoolean("deleted") == deleting)
        return reply.getLong("revision")
    }
}

// 같은 변경의 재시도만 같은 식별자를 쓴다. 다른 기기에서 만든 수정은 다른 파일을 올린다.
internal fun requestId(entry: JournalMoment): String = checkNotNull(entry.mutationId)

internal fun JournalMoment.sharedPhotoPath(): String? {
    if (photo.isEmpty()) return null
    val prefix = "${checkNotNull(familyId)}/${checkNotNull(authorId)}/${checkNotNull(stableId)}/"
    serverPhoto?.let {
        check(it.startsWith(prefix) && remoteRevision != null)
        return it
    }
    return "${prefix}${requestId(this)}/photo.jpg"
}
