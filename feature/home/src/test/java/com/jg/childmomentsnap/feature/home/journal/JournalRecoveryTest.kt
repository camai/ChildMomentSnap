package com.jg.childmomentsnap.feature.home.journal

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import androidx.test.core.app.ApplicationProvider
import com.jg.childmomentsnap.core.data.journal.JournalView
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalMoment
import java.io.File
import java.time.LocalDate
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JournalRecoveryTest {
    private val root = ApplicationProvider.getApplicationContext<Context>().cacheDir
    private val day = LocalDate.of(2024, 2, 29)
    private val prior = JournalMoment("old", day, null, "이전", "content://old/1", emptyList(), "나",
        "나만 보기", hidden = false, canEdit = true, localId = 1L, revision = 2L)
    private val signed = JournalView(family = FamilyState(userId = "guardian"), entries = listOf(prior))

    private fun parcel(bundle: Bundle): Bundle = Parcel.obtain().let { parcel ->
        try {
            parcel.writeBundle(bundle)
            assertTrue(parcel.dataSize() < 100_000)
            parcel.setDataPosition(0)
            checkNotNull(parcel.readBundle(javaClass.classLoader))
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun selectedDayTextChildrenAndCameraSurviveWithoutReplayingConsentOrSending() {
        val camera = File(File(root, "camera"), "${UUID.randomUUID()}.jpg")
        val editor = JournalEditor(day, "두 아이의 눈사람", Uri.fromFile(camera).toString(),
            selected = setOf("a", "b"), confirmed = true, consent = ConsentChoice("guardian", "version"),
            generated = "작성 중", suggestion = "처음 제안", proposalId = "report")
        val saved = parcel(JournalRecovery(root).snapshot(editor, "guardian", null, camera))
        val (resumed, restored) = checkNotNull(JournalRecovery(root).restore(saved, signed))
        assertEquals(editor.input(), resumed.input())
        assertEquals(editor.transcript, resumed.transcript)
        assertEquals(editor.proposalId, resumed.proposalId)
        assertEquals(editor.suggestion, resumed.suggestion)
        assertEquals(camera, restored)
        assertNotEquals(editor.requestId, resumed.requestId)
        assertFalse(resumed.confirmed)
        assertNull(resumed.consent)
    }

    @Test
    fun changedOwnerAccessOrRevisionCanNeverResurrectAnEdit() {
        val editor = JournalEditor.start(day, emptyList(), null, true, prior)
        val saved = parcel(JournalRecovery(root).snapshot(editor, "guardian", null, null))
        val next = JournalRecovery(root)
        assertNull(next.restore(saved, signed.copy(family = FamilyState())))
        assertNull(next.restore(saved, signed.copy(family = FamilyState(userId = "another"))))
        assertNull(next.restore(saved, signed.copy(family = signed.family.copy(role = "viewer"))))
        assertNull(next.restore(saved, signed.copy(entries = emptyList())))
        assertNull(next.restore(saved, signed.copy(entries = listOf(prior.copy(revision = 3)))))
        val copied = prior.copy(photo = "file:///protected.image")
        val resumed = checkNotNull(next.restore(saved, signed.copy(entries = listOf(copied))))
        assertEquals(copied.photo, resumed.first.photo)
        val selected = editor.copy(confirmed = true).changePhoto(prior.photo)
        assertTrue(selected.input().photoReselected)
        assertFalse(selected.confirmed)
        val selectedState = parcel(next.snapshot(selected, "guardian", null, null))
        assertTrue(checkNotNull(next.restore(selectedState, signed)).first.input().photoReselected)
    }

    @Test
    fun familyContentIsScopedAndCompletedInsertCannotBeReplayed() {
        val editor = JournalEditor(day, "두 아이", shared = true)
        val saved = parcel(JournalRecovery(root).snapshot(editor, "guardian", "home", null))
        val family = signed.copy(family = signed.family.copy(familyId = "home", role = "guardian"))
        val other = family.copy(family = family.family.copy(familyId = "elsewhere"))
        val complete = family.copy(entries = listOf(prior.copy(stableId = editor.saveId)))
        assertNull(JournalRecovery(root).restore(saved, other))
        assertNull(JournalRecovery(root).restore(saved, complete))
        assertEquals(editor.input(), JournalRecovery(root).restore(saved, family)?.first?.input())
    }

    @Test
    fun longPrivateDiaryDoesNotOverflowBinderOrLeavePlaintextInCache() {
        val editor = JournalEditor(day, "아이와 눈 내리는 길 ".repeat(65_536))
        val saved = parcel(JournalRecovery(root).snapshot(editor, null, null, null))
        val scratch = File(root, checkNotNull(saved.getString("file")))
        assertTrue(scratch.isFile)
        assertFalse(scratch.readText().contains("아이와 눈 내리는 길"))
        assertEquals(editor.transcript, JournalRecovery(root).restore(saved, JournalView())?.first?.transcript)
        assertFalse(scratch.exists())
    }
}
