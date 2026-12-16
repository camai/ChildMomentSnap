package com.jg.childmomentsnap.core.model

data class FamilyMember(val id: String, val name: String, val role: String, val blocked: Boolean)
data class FamilyInvite(
    val id: String,
    val role: String,
    val status: String,
    val name: String?,
    val expiresAt: String
)

data class FamilyState(
    val configured: Boolean = false,
    val userId: String? = null,
    val name: String? = null,
    val familyId: String? = null,
    val role: String? = null,
    val scopeVersion: Long = 0,
    val diaryCount: Int = 0,
    val children: List<JournalChild> = emptyList(),
    val members: List<FamilyMember> = emptyList(),
    val invites: List<FamilyInvite> = emptyList(),
    val pendingTransferTo: String? = null,
    val joinStatus: String? = null,
    val inviteCode: String? = null,
    val online: Boolean = false,
    val pendingDeletion: Boolean = false,
    val joinReference: String? = null
) {
    val canWrite: Boolean get() = role != "viewer" && (familyId == null || role in setOf("admin", "guardian"))
    val admin: Boolean get() = role == "admin"
}

sealed interface FamilyAction {
    class Login(val email: String, val password: String, val create: Boolean) : FamilyAction
    data class Register(val name: String, val adult: Boolean, val terms: Boolean) : FamilyAction
    data class Create(val nicknames: List<String>) : FamilyAction
    data class AddChild(val nickname: String) : FamilyAction
    data class Invite(val role: String) : FamilyAction
    class Accept(val code: String) : FamilyAction
    data class Approve(val inviteId: String) : FamilyAction
    data class Cancel(val inviteId: String) : FamilyAction
    data class Member(val id: String, val role: String) : FamilyAction
    data class Transfer(val id: String?) : FamilyAction
    data object AcceptTransfer : FamilyAction
    data class Leave(val close: Boolean) : FamilyAction
    data class DeleteAccount(val close: Boolean) : FamilyAction
    data class Block(val id: String, val blocked: Boolean) : FamilyAction
    data class Report(val userId: String, val entryId: String?, val reason: String) : FamilyAction
    data object Logout : FamilyAction
    data object Refresh : FamilyAction
    data object ClearCode : FamilyAction
}

data class DraftStatus(
    val enabled: Boolean = false,
    val consented: Boolean = false,
    val policyVersion: String? = null,
    val notice: String? = null,
    val remaining: Int = 0,
    val resetAt: String? = null,
    val pendingRevocation: Boolean = false,
    val monthlyLimit: Int? = null
)
