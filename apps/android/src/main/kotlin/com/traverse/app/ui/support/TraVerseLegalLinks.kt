package com.traverse.app.ui.support

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import com.traverse.app.BuildConfig
import com.traverse.designsystem.generated.LocalTvTheme
import java.net.URI

object TraVerseLegalLinks {
    const val DEFAULT_PRIVACY_POLICY_URL: String = "https://traverse-bike.pages.dev/privacy"
    const val DEFAULT_TERMS_OF_USE_URL: String = "https://traverse-bike.pages.dev/terms"

    val privacyPolicyUrl: String
        get() = resolvePrivacyPolicyUrl(BuildConfig.TRAVERSE_PRIVACY_POLICY_URL)

    val termsOfUseUrl: String
        get() = resolveTermsOfUseUrl(BuildConfig.TRAVERSE_TERMS_OF_USE_URL)

    fun resolvePrivacyPolicyUrl(overrideUrl: String? = null): String =
        resolveHttpsUrl(overrideUrl, DEFAULT_PRIVACY_POLICY_URL)

    fun resolveTermsOfUseUrl(overrideUrl: String? = null): String =
        resolveHttpsUrl(overrideUrl, DEFAULT_TERMS_OF_USE_URL)

    private fun resolveHttpsUrl(raw: String?, fallback: String): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        return runCatching {
            val uri = URI(trimmed)
            if (uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) {
                trimmed
            } else {
                fallback
            }
        }.getOrDefault(fallback)
    }
}

@Composable
fun TraVerseLegalLinksRow(
    modifier: Modifier = Modifier,
    privacyPolicyUrl: String = TraVerseLegalLinks.privacyPolicyUrl,
    termsOfUseUrl: String = TraVerseLegalLinks.termsOfUseUrl,
) {
    val theme = LocalTvTheme.current
    val uriHandler = LocalUriHandler.current

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LegalLinkItem(
            label = "Условия (EULA)",
            onClick = { runCatching { uriHandler.openUri(termsOfUseUrl) } },
        )
        Text(
            text = "·",
            style = theme.typography.bodyCaption.textStyle,
            color = theme.colors.inkMuted,
        )
        LegalLinkItem(
            label = "Политика приватности",
            onClick = { runCatching { uriHandler.openUri(privacyPolicyUrl) } },
        )
    }
}

@Composable
private fun LegalLinkItem(
    label: String,
    onClick: () -> Unit,
) {
    val theme = LocalTvTheme.current
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(horizontal = theme.metrics.spacingXs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = theme.typography.bodyCaption.textStyle.copy(textDecoration = TextDecoration.Underline),
            color = theme.colors.accentCorridor,
        )
    }
}
