package com.jg.childmomentsnap.core.ui.component.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.ui.R

enum class MomentsArt(@param:DrawableRes @get:DrawableRes internal val drawable: Int) {
    DIARY(R.drawable.core_ui_moments_diary),
    MONTH(R.drawable.core_ui_moments_month),
    FAMILY(R.drawable.core_ui_moments_family),
    WRITE(R.drawable.core_ui_moments_write),
    CAMERA(R.drawable.core_ui_moments_camera),
    MIC(R.drawable.core_ui_moments_mic),
    MAGIC(R.drawable.core_ui_moments_magic)
}

/** 글자가 있는 버튼에서는 설명을 비워 같은 동작을 두 번 읽지 않게 한다. */
@Composable
fun MomentsIcon(
    art: MomentsArt,
    modifier: Modifier = Modifier,
    contentDescription: String? = null
) {
    Image(
        painter = painterResource(art.drawable),
        contentDescription = contentDescription,
        modifier = modifier.size(28.dp)
    )
}
