package com.jg.childmomentsnap.feature.home.journal

import android.net.Uri
import android.os.Bundle
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.data.journal.JournalView
import java.io.File
import java.time.LocalDate
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** 시스템이 외부 사진 선택 도중 Activity를 회수할 때만 사용한다. 자동 전송하거나 저장하지 않는다. */
internal class JournalRecovery(private val cache: File) {
    private var overflow: File? = null

    fun snapshot(editor: JournalEditor, owner: String?, family: String?, camera: File?): Bundle = Bundle().apply {
        putString("owner", owner)
        putString("family", family.takeIf { editor.shared || editor.original?.familyId != null })
        putString("entry", editor.original?.key)
        putLong("revision", editor.original?.revision ?: 0)
        putLong("remote", editor.original?.remoteRevision ?: -1)
        putString("save", editor.saveId)
        putString("draft", editor.draftId)
        putString("draftPhoto", editor.draftOriginalPhoto)
        putLong("date", editor.date.toEpochDay())
        putStringArrayList("children", ArrayList(editor.selected))
        putBoolean("shared", editor.shared)
        putBoolean("direct", editor.direct)
        putString("proposal", editor.proposalId)
        putString("camera", camera?.name)
        putString("photo", editor.photo.takeUnless { it == editor.original?.photo && !editor.photoReselected })
        putBoolean("reselected", editor.photoReselected)
        val words = JSONObject().put("source", editor.transcript)
            .put("generated", editor.generated).put("suggestion", editor.suggestion)
        val content = words.toString()
        // 긴 일기를 다른 구성 요소와 함께 Binder로 보내지 않는다. 일회용 키는 saved state에만 둔다.
        if (content.length <= 32_768) {
            putString("words", content)
            discard()
        } else {
            val cipher = Cipher.getInstance(ALGORITHM)
            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(content.toByteArray())
            val file = File.createTempFile("journal-", ".draft", cache)
            try {
                file.writeBytes(encrypted)
            } catch (e: Exception) {
                file.delete()
                throw e
            }
            discard()
            overflow = file
            putString("file", file.name)
            putByteArray("key", key.encoded)
            putByteArray("iv", cipher.iv)
        }
    }

    private fun words(saved: Bundle): JSONObject {
        saved.getString("words")?.let { return JSONObject(it) }
        val name = checkNotNull(saved.getString("file"))
        require(name.matches(Regex("journal-[a-zA-Z0-9-]+[.]draft")))
        val file = File(cache, name)
        return try {
            val cipher = Cipher.getInstance(ALGORITHM)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(checkNotNull(saved.getByteArray("key")), "AES"),
                GCMParameterSpec(128, checkNotNull(saved.getByteArray("iv"))))
            JSONObject(String(cipher.doFinal(file.readBytes()), Charsets.UTF_8))
        } finally {
            file.delete()
        }
    }

    fun restore(saved: Bundle, view: JournalView): Pair<JournalEditor, File?>? = safeRunCatching {
        require(view.family.userId == saved.getString("owner") && view.family.canWrite)
        saved.getString("family")?.let { require(it == view.family.familyId) }
        val save = checkNotNull(saved.getString("save"))
        val original = saved.getString("entry")?.let { id ->
            val current = (view.entries + view.undated).first { it.key == id }
            require(current.canEdit && current.revision == saved.getLong("revision") &&
                (current.remoteRevision ?: -1) == saved.getLong("remote"))
            current
        }
        // 저장 직후에 프로세스가 종료된 경우 같은 글을 두 번 새로 만들지 않는다.
        if (original == null) require(view.entries.none { it.stableId == save })
        val draft = saved.getString("draft")
        if (draft != null) require(view.drafts.any { it.id == draft })
        val photo = saved.getString("photo") ?: original?.photo.orEmpty()
        val camera = saved.getString("camera")?.let { name ->
            require(name == UUID.fromString(name.removeSuffix(".jpg")).toString() + ".jpg")
            File(File(cache, "camera"), name).takeIf { Uri.fromFile(it).toString() == photo }
        }
        val words = words(saved)
        JournalEditor(
            date = LocalDate.ofEpochDay(saved.getLong("date")), transcript = words.getString("source"),
            generated = if (words.has("generated")) words.getString("generated") else null,
            suggestion = if (words.has("suggestion")) words.getString("suggestion") else null,
            selected = checkNotNull(saved.getStringArrayList("children")).toSet(),
            shared = saved.getBoolean("shared"), direct = saved.getBoolean("direct"),
            photo = photo, photoReselected = saved.getBoolean("reselected"),
            draftId = draft, draftOriginalPhoto = saved.getString("draftPhoto"), saveId = save, original = original, proposalId = saved.getString("proposal")
        ) to camera
    }.getOrNull()

    fun discard() {
        overflow?.delete()
        overflow = null
    }

    private companion object {
        const val ALGORITHM = "AES/GCM/NoPadding"
    }
}
