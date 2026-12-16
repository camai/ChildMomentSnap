package com.jg.childmomentsnap.apps.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.jg.childmomentsnap.apps.BuildConfig
import com.jg.childmomentsnap.feature.home.journal.MomentsHome

@Composable
fun CmsApp(modifier: Modifier = Modifier) {
    MomentsHome(modifier, publicSite = BuildConfig.PUBLIC_SITE_URL)
}
