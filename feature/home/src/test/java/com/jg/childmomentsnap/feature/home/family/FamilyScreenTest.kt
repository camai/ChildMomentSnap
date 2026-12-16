package com.jg.childmomentsnap.feature.home.family

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import com.jg.childmomentsnap.core.model.DraftStatus
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.FamilyInvite
import com.jg.childmomentsnap.core.model.FamilyMember
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp")
class FamilyScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = FamilyState(configured = true, online = true, userId = "self", name = "내 별명")
    private val admin = account.copy(
        familyId = "space", role = "admin", diaryCount = 7,
        children = listOf(JournalChild("a", "첫째", "space"), JournalChild("b", "둘째", "space")),
        members = listOf(
            FamilyMember("self", "내 별명", "admin", false),
            FamilyMember("other", "다른 보호자", "guardian", false)
        )
    )
    private val invite = FamilyInvite("invitation", "viewer", "accepted", "가입자", "2099-01-01T00:00:00Z")
    private var state by mutableStateOf(admin)
    private var activeDraft by mutableStateOf(DraftStatus())
    private val actions = mutableListOf<FamilyAction>()
    private val added = mutableListOf<String>()
    private var revoked = 0
    private val opened = mutableListOf<String>()

    @Test
    fun localChildCanBeAddedWithoutAConfiguredServerButDuplicatesAreDisabled() {
        state = FamilyState()
        show()
        compose.onNodeWithText("로그인").assertDoesNotExist()
        click("기기에 아이 추가")
        val input = compose.onNodeWithTag("family_child_name")
        input.performTextInput("기기 별명")
        compose.onNodeWithText("기기에 아이 추가").assertIsNotEnabled()
        input.performTextInput(" 둘")
        click("기기에 아이 추가")
        compose.runOnIdle {
            assertEquals(listOf("기기 별명 둘"), added)
            assertTrue(actions.isEmpty())
        }
    }

    @Test
    fun guestCanRecheckDeletionWithoutLoggingInOrSubmittingAnotherDeletion() {
        state = FamilyState(configured = true, pendingDeletion = true)
        show()
        compose.onNodeWithText("로그인").assertExists()
        click("삭제 접수 다시 확인")
        compose.runOnIdle {
            assertEquals(listOf<FamilyAction>(FamilyAction.Refresh), actions)
            state = state.copy(pendingDeletion = false)
        }
        compose.onNodeWithText("삭제 접수 다시 확인").assertDoesNotExist()
        compose.onNodeWithText("로그인").assertExists()
    }

    @Test
    fun noticeIsAvailableBeforeSubmittingCredentialsAndNeverIncludesTheSessionInWebLinks() {
        state = FamilyState(configured = true)
        show(site = "https://service.example.org/moments")
        click("새 계정 만들기")
        click("개인정보 안내")
        dialogContains("녹음 파일을 보관하지 않아요")
        dialogContains("일기의 공개 범위와 관계없이")
        click("개인정보처리방침")
        click("문의하기")
        confirm("닫기")
        compose.runOnIdle { state = admin }
        compose.onNodeWithContentDescription("내 설정").performClick()
        click("신고 방법과 처리 절차")
        click("웹에서 계정 삭제 요청")
        compose.runOnIdle {
            assertTrue(actions.isEmpty())
            assertEquals(listOf(
                "https://service.example.org/moments/privacy/",
                "https://service.example.org/moments/privacy/#contact",
                "https://service.example.org/moments/privacy/#reporting",
                "https://service.example.org/moments/account-deletion/"
            ), opened)
        }
    }

    @Test
    fun guestCanReadLocalNoticeWithoutDeadLinksOrAnAccount() {
        state = FamilyState()
        show(fontScale = 2f)
        compose.onNodeWithContentDescription("내 설정").performClick()
        click("개인정보 안내")
        dialogContains("로그아웃해도 기기에 남아요")
        confirm("닫기")
        compose.onNodeWithText("웹에서 계정 삭제 요청").assertDoesNotExist()
        compose.onNodeWithText("개인정보처리방침").assertDoesNotExist()
        compose.runOnIdle { assertTrue(actions.isEmpty() && opened.isEmpty()) }
    }

    @Test
    fun loginClearsPasswordAndRegistrationNeedsBothChecks() {
        state = FamilyState(configured = true)
        show()
        click("새 계정 만들기")
        compose.onNodeWithTag("family_email").performTextInput("user@example.invalid")
        compose.onNodeWithTag("family_password").performTextInput("x".repeat(10))
        click("가입하기")
        compose.onNodeWithText("가입하기").assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue((actions.single() as FamilyAction.Login).create)
            state = account.copy(name = null)
        }
        compose.onNodeWithTag("family_name").performTextInput("보호자")
        compose.onNodeWithText("표시 이름 등록").assertIsNotEnabled()
        click("이 계정을 사용하는 본인은 성인입니다.")
        compose.onNodeWithText("표시 이름 등록").assertIsNotEnabled()
        click("가족 글 공유 약관에 동의합니다.")
        click("표시 이름 등록")
        compose.runOnIdle { assertEquals(FamilyAction.Register("보호자", true, true), actions.last()) }
    }

    @Test
    fun createSendsOnlyExplicitlyChosenLocalAliases() {
        state = account
        show()
        compose.onNodeWithText("선택한 별명으로 가족 만들기").assertIsNotEnabled()
        compose.onNodeWithText("다른 가족 정보", substring = true).assertDoesNotExist()
        click("기기 별명")
        click("선택한 별명으로 가족 만들기")
        compose.runOnIdle { assertEquals(FamilyAction.Create(listOf("기기 별명")), actions.single()) }
    }

    @Test
    fun onlyCompleteCodeCanBeAcceptedAndPendingAccountSeesNoSharedInformation() {
        state = account
        show()
        val field = compose.onNodeWithTag("family_invite_input")
        field.performTextInput("a".repeat(31))
        compose.onNodeWithText("초대 수락").assertIsNotEnabled()
        field.performTextInput("a")
        click("초대 수락")
        compose.onNodeWithText("초대 수락").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(32, (actions.single() as FamilyAction.Accept).code.length)
            state = admin.copy(familyId = null, role = null, joinStatus = "accepted", invites = listOf(invite))
        }
        compose.onNodeWithText("관리자 승인 대기 중").assertIsDisplayed()
        assertNoFamilyData()
        compose.onNodeWithText("초대 수락").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(joinStatus = "cancelled") }
        compose.onNodeWithText("초대를 취소했어요", substring = true).assertIsDisplayed()
        compose.runOnIdle { state = state.copy(joinStatus = "expired") }
        compose.onNodeWithText("초대가 만료됐어요", substring = true).assertIsDisplayed()
        compose.runOnIdle { state = state.copy(joinStatus = "used") }
        compose.onNodeWithText("이미 사용한 코드예요", substring = true).assertIsDisplayed()
        compose.runOnIdle { state = state.copy(joinStatus = "revoked") }
        compose.onNodeWithText("가족 접근 권한이 회수됐어요.", substring = true).assertIsDisplayed()
        assertNoFamilyData()
    }

    @Test
    fun adminReviewsCurrentScopeAndViewerIsDefault() {
        show()
        compose.onNodeWithText("새 일기는 ‘나만 보기’로 시작해요.", substring = true).assertExists()
        compose.onNodeWithText("‘가족’을 직접 선택해 주세요.", substring = true).assertExists()
        click("가족 초대하기")
        compose.onNodeWithText("읽기 전용").assertIsSelected()
        click("초대 내용 확인")
        dialogContains("첫째 · 둘째의 기존 가족 일기 7개")
        confirm("초대 코드 만들기")
        compose.runOnIdle { assertEquals(FamilyAction.Invite("viewer"), actions.single()) }
        click("가족 초대하기")
        compose.onNode(hasText("보호자") and isNotSelected()).performScrollTo().performClick()
        click("초대 내용 확인")
        confirm("초대 코드 만들기")
        compose.runOnIdle { assertEquals(FamilyAction.Invite("guardian"), actions.last()) }
    }

    @Test
    fun sameDisplayNameCanBeMatchedToTheRightPendingInvitationWithoutExposingFamilyData() {
        val first = invite.copy(id = "17ab42c0-f1ef-4ca9-833e-569e6997c002")
        val second = invite.copy(id = "9cfe1319-4bcd-4c70-a103-a24f23b12e86")
        state = account.copy(joinStatus = "accepted", joinReference = "9cfe1319")
        show()
        compose.onNodeWithText("초대 확인 표시 9CFE-1319").assertExists()
        compose.onNodeWithText("초대 확인 표시 17AB-42C0").assertDoesNotExist()
        assertNoFamilyData()
        compose.runOnIdle { state = state.copy(joinStatus = "cancelled") }
        compose.onNodeWithText("초대 확인 표시 9CFE-1319").assertDoesNotExist()
        compose.runOnIdle { state = admin.copy(invites = listOf(first, second)) }
        compose.onNodeWithText("초대 확인 표시 17AB-42C0").assertExists()
        compose.onNodeWithText("초대 확인 표시 9CFE-1319").assertExists()
        compose.onAllNodesWithText("가입 승인")[1].performScrollTo().performClick()
        dialogContains("9CFE-1319")
        dialogContains("표시가 없다면")
        dialogContains("승인을 미뤄 주세요")
        confirm("승인하기")
        compose.runOnIdle { assertEquals(FamilyAction.Approve(second.id), actions.single()) }
    }

    @Test
    fun approvingUsesLatestCountAndLosingAdminHidesApplicants() {
        state = admin.copy(invites = listOf(invite))
        show()
        click("가입 승인")
        dialogContains("가입자 님을 읽기 전용")
        compose.runOnIdle { state = state.copy(scopeVersion = 2, diaryCount = 8) }
        compose.onNodeWithText("승인하기").assertDoesNotExist()
        click("가입 승인")
        dialogContains("첫째 · 둘째의 기존 가족 일기 8개")
        confirm("승인하기")
        compose.runOnIdle {
            assertEquals(FamilyAction.Approve("invitation"), actions.single())
            state = state.copy(role = "viewer")
        }
        compose.onNodeWithText("가입자", substring = true).assertDoesNotExist()
        compose.onNodeWithText("가족 초대하기").assertDoesNotExist()
        compose.onNodeWithText("가족에 아이 추가").assertDoesNotExist()
        compose.runOnIdle { state = admin.copy(online = false) }
        assertNoFamilyData()
    }

    @Test
    fun expiredInvitationDoesNotRevealNameOrAllowApproval() {
        state = admin.copy(invites = listOf(invite.copy(expiresAt = "2001-01-01T00:00:00Z")))
        show()
        compose.onNodeWithText("만료된 초대", substring = true).assertExists()
        compose.onNodeWithText("가입 승인").assertDoesNotExist()
        compose.onNodeWithText("가입자", substring = true).assertDoesNotExist()
        compose.runOnIdle { state = admin.copy(invites = listOf(invite.copy(status = "issued"))) }
        compose.onNodeWithText("가입자", substring = true).assertDoesNotExist()
        click("초대 취소")
        confirm("초대 취소하기")
        compose.runOnIdle { assertEquals(FamilyAction.Cancel("invitation"), actions.single()) }
    }

    @Test
    fun viewerCanBlockAndReportButCannotChangeRolesOrRevokeAccess() {
        state = admin.copy(role = "viewer")
        show()
        compose.onNodeWithContentDescription("다른 보호자 구성원 설정").performScrollTo().performClick()
        compose.onNodeWithText("관리자 역할 넘기기").assertDoesNotExist()
        compose.onNodeWithText("접근 권한 회수").assertDoesNotExist()
        click("사용자 차단")
        confirm("차단하기")
        click("사용자 신고")
        compose.onNodeWithText("신고 보내기").assertIsNotEnabled()
        compose.onNodeWithTag("family_report").performTextInput("스팸")
        click("신고 보내기")
        compose.runOnIdle {
            assertEquals(FamilyAction.Block("other", true), actions.first())
            assertEquals(FamilyAction.Report("other", null, "스팸"), actions.last())
        }
    }

    @Test
    fun adminCanProposeTransferOrRemoveOnlyAnotherMember() {
        show()
        compose.onNodeWithContentDescription("내 별명 구성원 설정").assertDoesNotExist()
        compose.onNodeWithContentDescription("다른 보호자 구성원 설정").performScrollTo().performClick()
        click("관리자 역할 넘기기")
        confirm("역할 제안")
        click("읽기 전용으로 변경")
        confirm("역할 변경")
        click("접근 권한 회수")
        dialogContains("다른 사람의 글은 남아요")
        confirm("권한 회수")
        compose.runOnIdle {
            assertEquals(
                listOf(
                    FamilyAction.Transfer("other"), FamilyAction.Member("other", "viewer"),
                    FamilyAction.Member("other", "remove")
                ),
                actions
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h800dp")
    fun settingsRequireConfirmationToRevokeConsentOrCloseFamilyAtDoubleFontSize() {
        show(fontScale = 2f, draft = DraftStatus(enabled = true, consented = true, remaining = 0,
            monthlyLimit = 8, resetAt = "2026-12-31T15:00:00Z"))
        compose.onNodeWithContentDescription("내 설정").performClick()
        compose.onNodeWithText("이번 달 8회 중 0회 남음 · 1월 1일 갱신 (한국 시간)").performScrollTo().assertIsDisplayed()
        click("AI 전송 동의 철회")
        confirm("동의 철회하기")
        compose.runOnIdle { assertEquals(1, revoked) }
        click("계정 삭제 요청")
        dialogContains("다른 사람이 공유한 글도 함께 사라져요")
        dialogContains("접수가 확인되면 이 계정의 일기와 아이 별명도 이 기기에서 지워요. 계정으로 옮기지 않은 기기 일기는 남아요.")
        dialogContains("연결이 끊기면 30일 안에 이 앱에서 접수를 다시 확인해 주세요.")
        confirm("취소")
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
        click("가족 공간 종료")
        confirm("공간 종료하기")
        compose.runOnIdle { assertEquals(FamilyAction.Leave(true), actions.single()) }
    }

    @Test
    fun inviteCodeDisappearsOnRoleLossAndDismissingRequestsImmediateClear() {
        state = admin.copy(inviteCode = "f".repeat(32))
        show()
        compose.onNodeWithText("한 사람에게만 전달하세요").assertIsDisplayed()
        confirm("닫기")
        compose.runOnIdle {
            assertEquals(FamilyAction.ClearCode, actions.single())
            state = state.copy(role = "viewer")
        }
        compose.onNodeWithText("한 사람에게만 전달하세요").assertDoesNotExist()
        compose.onNodeWithText("코드 복사").assertDoesNotExist()
    }

    @Test
    fun contactInformationInDisplayNamesIsNotShownOrApproved() {
        val contact = "member@example.invalid"
        state = admin.copy(
            members = listOf(FamilyMember("other", contact, "guardian", false)),
            invites = listOf(invite.copy(name = contact))
        )
        show()
        compose.onNodeWithText(contact, substring = true).assertDoesNotExist()
        compose.onNodeWithText("가입 승인").assertDoesNotExist()
    }

    @Test
    fun offlineStopCanBeRetriedAfterReconnectionEvenAfterChangingToViewer() {
        state = admin.copy(online = false)
        show(draft = DraftStatus(enabled = true, consented = true))
        compose.onNodeWithContentDescription("내 설정").performClick()
        click("이 기기에서 AI 전송 중지")
        confirm("중지하기")
        compose.runOnIdle {
            assertEquals(1, revoked)
            activeDraft = DraftStatus(pendingRevocation = true)
        }
        compose.onNodeWithText("서버 동의 철회 대기 중").assertExists()
        compose.onNodeWithText("AI 전송 동의 철회 다시 요청").assertIsNotEnabled()
        compose.runOnIdle { state = admin.copy(role = "viewer") }
        click("AI 전송 동의 철회 다시 요청")
        confirm("다시 요청하기")
        compose.runOnIdle {
            assertEquals(2, revoked)
            activeDraft = DraftStatus()
        }
        compose.onNodeWithText("서버 동의 철회 대기 중").assertDoesNotExist()
        compose.onNodeWithText("이전 AI 전송 동의 철회").assertIsEnabled()
    }

    @Test
    fun nonAdminLeavingAndDeletingDoNotCloseOtherMembersSpace() {
        state = admin.copy(role = "guardian", pendingTransferTo = "self")
        show()
        click("관리자 역할 수락")
        confirm("관리 맡기")
        compose.onNodeWithContentDescription("내 설정").performClick()
        compose.onNodeWithText("로그아웃하면 이 계정의 일기와 아이 별명은 숨겨져요. 계정으로 옮기지 않은 기기 일기는 계속 보여요.").assertExists()
        click("가족 나가기")
        dialogContains("다른 사람이 공유한 글은 남아요")
        dialogContains("기기의 개인 일기는 남아요")
        confirm("나가기")
        click("계정 삭제 요청")
        dialogContains("접수가 확인되면 이 계정의 일기와 아이 별명도 이 기기에서 지워요. 계정으로 옮기지 않은 기기 일기는 남아요.")
        dialogContains("연결이 끊기면 30일 안에 이 앱에서 접수를 다시 확인해 주세요.")
        confirm("삭제 요청하기")
        compose.runOnIdle {
            assertEquals(
                listOf(FamilyAction.AcceptTransfer, FamilyAction.Leave(false), FamilyAction.DeleteAccount(false)),
                actions
            )
        }
    }

    private fun show(fontScale: Float = 1f, draft: DraftStatus = DraftStatus(), site: String = "") {
        activeDraft = draft
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
                LocalPublicSite provides site,
                LocalUriHandler provides object : UriHandler {
                    override fun openUri(uri: String) { opened += uri }
                }
            ) {
                MomentsTheme(darkTheme = false) {
                    FamilyScreen(
                        state = state,
                        localChildren = listOf(
                            JournalChild("local", "기기 별명"),
                            JournalChild("other", "기기 별명 둘째"),
                            JournalChild("remote", "다른 가족 정보", "remote")
                        ),
                        draft = activeDraft,
                        busy = false,
                        onAction = { actions += it },
                        onAddLocalChild = { added += it },
                        onRevoke = { revoked++ }
                    )
                }
            }
        }
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    private fun confirm(label: String) {
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(label)).performClick()
    }

    private fun dialogContains(fragment: String) {
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(fragment, substring = true)).assertExists()
    }

    private fun assertNoFamilyData() {
        listOf("첫째", "다른 보호자", "가입자", "함께 보는 일기").forEach {
            compose.onNodeWithText(it, substring = true).assertDoesNotExist()
        }
    }
}
