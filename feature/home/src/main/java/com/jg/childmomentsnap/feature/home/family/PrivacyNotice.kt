package com.jg.childmomentsnap.feature.home.family

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.dp

// The app supplies a validated HTTPS origin and optional directory at build time.
internal val LocalPublicSite = staticCompositionLocalOf { "" }

@Composable
internal fun PrivacyNotice(showLinks: Boolean = false) {
    val browser = LocalUriHandler.current
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text("개인정보 안내")
    }
    if (showLinks) PolicyLinks(browser)
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text("내 기록은 어디에 남나요?") },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("일기와 사진")
                    Text("‘나만 보기’ 일기는 계정에 연결해도 이 기기에만 저장해요. 다른 휴대폰에서는 복구할 수 없어요. 로그인하기 전에 쓴 글은 계정으로 옮기지 않으면 로그아웃해도 기기에 남아요.")
                    Text("가족과 공유할 때")
                    Text("가입할 때 이메일과 비밀번호를 인증 서버에 보내요. 가족에게는 이메일 대신 표시 이름과 역할이 보여요. ‘가족’으로 저장한 글과 사진은 나중에 승인된 가족도 볼 수 있어요.")
                    Text("관리자는 초대받은 분과 화면의 초대 확인 표시를 맞춰 볼 수 있어요. 가족에서 제외되면 본인에게 접근 권한이 사라졌다고 알려 드려요.")
                    Text("말하기와 AI 초안")
                    Text("음성 인식 서비스가 기기 밖에서 음성을 처리할 수 있어요. 이 앱은 녹음 파일을 보관하지 않아요.")
                    Text("AI 전송에 동의하면 일기의 공개 범위와 관계없이 직접 확인한 문장과 선택한 사진 한 장을 보내요. 사진 속 얼굴과 문장에 적은 이름은 남을 수 있어요.")
                    Text("삭제와 신고")
                    Text("‘가족’의 ‘내 설정’에서 AI 동의를 철회하거나 계정 삭제를 요청할 수 있어요. 가족 일기와 AI 초안은 해당 화면에서 신고할 수 있어요.")
                    if (!showLinks) PolicyLinks(browser)
                }
            },
            confirmButton = { TextButton(onClick = { expanded = false }) { Text("닫기") } }
        )
    }
}

@Composable
private fun PolicyLinks(browser: UriHandler) {
    val base = LocalPublicSite.current
    if (base.isBlank()) return
    var unavailable by remember { mutableStateOf(false) }
    // No account, content, confirmation code or session is appended to public links.
    val links = listOf(
        "개인정보처리방침" to "privacy/",
        "신고 방법과 처리 절차" to "privacy/#reporting",
        "문의하기" to "privacy/#contact",
        "웹에서 계정 삭제 요청" to "account-deletion/"
    )
    for ((title, path) in links) {
        TextButton(
            onClick = {
                unavailable = try {
                    browser.openUri("$base/$path")
                    false
                } catch (_: IllegalArgumentException) {
                    true
                } catch (_: ActivityNotFoundException) {
                    true
                } catch (_: SecurityException) {
                    true
                }
            },
            modifier = Modifier.heightIn(min = 48.dp)
        ) { Text(title) }
    }
    if (unavailable) {
        Text("웹 페이지를 열 수 없어요. 기기의 브라우저 설정을 확인해 주세요.", color = MaterialTheme.colorScheme.error)
    }
}
