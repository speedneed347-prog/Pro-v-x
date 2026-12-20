package com.mediax.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.Https
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mediax.browser.data.SitePrivacyEntity
import com.mediax.browser.domain.BrowserSettings
import com.mediax.browser.domain.BrowserTab
import com.mediax.browser.domain.PrivacyStats
import com.mediax.browser.domain.SiteSecurityState

@Composable
fun PrivacyDashboardSheet(
    tab: BrowserTab,
    settings: BrowserSettings,
    privacyStats: PrivacyStats,
    siteOverride: SitePrivacyEntity?,
    onUpdateSitePrivacy: (String, (SitePrivacyEntity) -> SitePrivacyEntity) -> Unit,
    onUpdateGlobalSettings: ((BrowserSettings) -> BrowserSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val host = tab.host
    val hasSite = host.isNotBlank() && !tab.isHome
    val shieldsOn = siteOverride?.shieldsEnabled ?: true
    val blockAds = if (hasSite) (siteOverride?.blockAds ?: settings.blockAds) else settings.blockAds
    val blockTrackers = if (hasSite) (siteOverride?.blockTrackers ?: settings.blockTrackers) else settings.blockTrackers
    val jsEnabled = if (hasSite) (siteOverride?.javaScriptEnabled ?: settings.javaScriptEnabled) else settings.javaScriptEnabled
    val cookiesEnabled = if (hasSite) (siteOverride?.cookiesEnabled ?: settings.cookiesEnabled) else settings.cookiesEnabled

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("privacy_dashboard_sheet"),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "ShieldX Privacy Dashboard",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close privacy dashboard")
                }
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Connection Security Summary
                item {
                    val (secTitle, secDesc, secIcon, secTint) = when (tab.securityState) {
                        SiteSecurityState.HTTPS_SECURE -> Quad(
                            "Connection is Secure (HTTPS)",
                            "Traffic with $host is encrypted via TLS.",
                            Icons.Rounded.Https,
                            ShieldXPalette.SecureEmerald
                        )
                        SiteSecurityState.HTTP_INSECURE -> Quad(
                            "Connection Not Encrypted (HTTP)",
                            "Avoid entering passwords or sensitive info on this site.",
                            Icons.Rounded.LockOpen,
                            ShieldXPalette.WarningAmber
                        )
                        SiteSecurityState.SSL_ERROR -> Quad(
                            "Certificate Warning",
                            tab.sslErrorMessage ?: "TLS certificate verification failed.",
                            Icons.Rounded.GppBad,
                            ShieldXPalette.DangerRose
                        )
                        SiteSecurityState.INTERNAL_HOME -> Quad(
                            "ShieldX Protection Active",
                            "Global privacy guards apply to every website you visit.",
                            Icons.Rounded.Shield,
                            MaterialTheme.colorScheme.primary
                        )
                    }

                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(secIcon, contentDescription = null, tint = secTint, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(secTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(secDesc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                // Real Counter Card
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = if (hasSite) "Blocked on $host" else "Lifetime Blocked Requests",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                CounterColumn(
                                    count = if (hasSite) tab.blockedAdsCount.toLong() else privacyStats.totalAdsBlocked,
                                    label = "Ads Blocked"
                                )
                                CounterColumn(
                                    count = if (hasSite) tab.blockedTrackersCount.toLong() else privacyStats.totalTrackersBlocked,
                                    label = "Trackers Blocked"
                                )
                                CounterColumn(
                                    count = if (hasSite) tab.blockedPopupsCount.toLong() else privacyStats.totalPopupsBlocked,
                                    label = "Pop-ups Blocked"
                                )
                            }
                        }
                    }
                }

                // Per-site or Global toggles
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(vertical = 6.dp)) {
                            if (hasSite) {
                                PrivacyToggleRow(
                                    title = "Shields for $host",
                                    subtitle = if (shieldsOn) "Protection is UP for this site" else "Protection is DOWN for this site",
                                    checked = shieldsOn,
                                    onCheckedChange = { enabled ->
                                        onUpdateSitePrivacy(host) { it.copy(shieldsEnabled = enabled) }
                                    },
                                    tag = "site_shields_master_toggle"
                                )
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            }
                            PrivacyToggleRow(
                                title = "Block Ads",
                                subtitle = "Blocks known ad network requests",
                                checked = blockAds,
                                onCheckedChange = { checked ->
                                    if (hasSite) {
                                        onUpdateSitePrivacy(host) { it.copy(blockAds = checked) }
                                    } else {
                                        onUpdateGlobalSettings { it.copy(blockAds = checked) }
                                    }
                                },
                                tag = "privacy_block_ads_toggle"
                            )
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            PrivacyToggleRow(
                                title = "Block Trackers",
                                subtitle = "Blocks analytics & cross-site tracking hosts",
                                checked = blockTrackers,
                                onCheckedChange = { checked ->
                                    if (hasSite) {
                                        onUpdateSitePrivacy(host) { it.copy(blockTrackers = checked) }
                                    } else {
                                        onUpdateGlobalSettings { it.copy(blockTrackers = checked) }
                                    }
                                },
                                tag = "privacy_block_trackers_toggle"
                            )
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            PrivacyToggleRow(
                                title = "Block Pop-ups",
                                subtitle = "Stops automatic unwanted windows",
                                checked = settings.blockPopups,
                                onCheckedChange = { checked ->
                                    onUpdateGlobalSettings { it.copy(blockPopups = checked) }
                                },
                                tag = "privacy_block_popups_toggle"
                            )
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            PrivacyToggleRow(
                                title = "JavaScript",
                                subtitle = if (hasSite) "Per-site JS control for $host" else "Allow websites to run JavaScript",
                                checked = jsEnabled,
                                onCheckedChange = { checked ->
                                    if (hasSite) {
                                        onUpdateSitePrivacy(host) { it.copy(javaScriptEnabled = checked) }
                                    } else {
                                        onUpdateGlobalSettings { it.copy(javaScriptEnabled = checked) }
                                    }
                                },
                                tag = "privacy_js_toggle"
                            )
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            PrivacyToggleRow(
                                title = "Cookies",
                                subtitle = if (hasSite) "Per-site cookie permission" else "Allow websites to store cookies",
                                checked = cookiesEnabled,
                                onCheckedChange = { checked ->
                                    if (hasSite) {
                                        onUpdateSitePrivacy(host) { it.copy(cookiesEnabled = checked) }
                                    } else {
                                        onUpdateGlobalSettings { it.copy(cookiesEnabled = checked) }
                                    }
                                },
                                tag = "privacy_cookies_toggle"
                            )
                        }
                    }
                }

                // Real intercepted hostnames list
                item {
                    Text(
                        text = "Intercepted Domains on This Page (${tab.blockedHosts.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (tab.blockedHosts.isEmpty()) {
                    item {
                        Text(
                            text = if (hasSite) {
                                "No ad or tracker requests have been intercepted on this page yet."
                            } else {
                                "Visit any website to inspect live blocked ad and tracker domains here."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(tab.blockedHosts) { blockedHost ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Block,
                                    contentDescription = "Blocked",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = blockedHost,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CounterColumn(count: Long, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PrivacyToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
