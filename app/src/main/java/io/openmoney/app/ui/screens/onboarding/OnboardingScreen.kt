package io.openmoney.app.ui.screens.onboarding

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog

@Composable
fun OnboardingScreen(
    isBusy: Boolean = false,
    errorMessage: String? = null,
    onSuppressNextBackgroundLock: () -> Unit = {},
    onCompleteWithStarterData: (baseCurrency: String) -> Unit,
    onCompleteBlank: (baseCurrency: String) -> Unit,
    onImport1MoneyCsv: (baseCurrency: String, uri: Uri) -> Unit
) {
    var step by rememberSaveable { mutableIntStateOf(1) }
    var selectedCurrency by rememberSaveable { mutableStateOf("USD") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var localBusy by remember { mutableStateOf(false) }

    // Clear local double-tap lock if parent finishes or returns an error
    LaunchedEffect(isBusy, errorMessage) {
        if (!isBusy) localBusy = false
    }

    val effectiveBusy = isBusy || localBusy
    BackHandler(enabled = step == 2 && !effectiveBusy) { step = 1 }

    val csvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            localBusy = true
            onImport1MoneyCsv(selectedCurrency, uri)
        } else {
            localBusy = false
        }
    }

    val filteredCurrencies = remember(searchQuery) {
        if (searchQuery.isBlank()) CurrencyCatalog.defaultCurrencies
        else {
            val q = searchQuery.trim().lowercase()
            CurrencyCatalog.defaultCurrencies.filter {
                it.code.lowercase().contains(q) ||
                    it.name.lowercase().contains(q) ||
                    it.symbol.lowercase().contains(q)
            }
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AccountBalanceWallet,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.onboarding_welcome),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.onboarding_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (step == 1) {
                Text(
                    text = "1 / 2 — ${stringResource(R.string.onboarding_step1_title)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filteredCurrencies, key = { it.code }) { currency ->
                        val isSelected = currency.code == selectedCurrency
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                }
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedCurrency = currency.code }
                        ) {
                            ListItem(
                                headlineContent = {
                                    Text("${currency.code} (${currency.symbol})", fontWeight = FontWeight.SemiBold)
                                },
                                supportingContent = { Text(currency.name) },
                                trailingContent = {
                                    if (isSelected) {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
                Button(
                    onClick = { step = 2 },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("${stringResource(R.string.next)} ($selectedCurrency)")
                }
            } else {
                Text(
                    text = "2 / 2 — ${stringResource(R.string.onboarding_step2_title)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(Modifier.height(4.dp))

                OnboardingOptionCard(
                    icon = Icons.Rounded.AutoAwesome,
                    title = stringResource(R.string.onboarding_starter_pack),
                    description = stringResource(R.string.onboarding_starter_pack_desc),
                    highlighted = true,
                    enabled = !effectiveBusy,
                    onClick = {
                        if (!effectiveBusy) {
                            localBusy = true
                            onCompleteWithStarterData(selectedCurrency)
                        }
                    }
                )

                OnboardingOptionCard(
                    icon = Icons.Rounded.FileUpload,
                    title = stringResource(R.string.onboarding_import_1money),
                    description = stringResource(R.string.onboarding_import_1money_desc),
                    highlighted = false,
                    enabled = !effectiveBusy,
                    onClick = {
                        if (!effectiveBusy) {
                            localBusy = true
                            onSuppressNextBackgroundLock()
                            csvLauncher.launch(arrayOf("text/*", "text/csv", "application/octet-stream"))
                        }
                    }
                )

                OnboardingOptionCard(
                    icon = Icons.AutoMirrored.Rounded.NoteAdd,
                    title = stringResource(R.string.onboarding_blank),
                    description = stringResource(R.string.onboarding_blank_desc),
                    highlighted = false,
                    enabled = !effectiveBusy,
                    onClick = {
                        if (!effectiveBusy) {
                            localBusy = true
                            onCompleteBlank(selectedCurrency)
                        }
                    }
                )

                Spacer(Modifier.weight(1f))

                OutlinedButton(
                    onClick = { step = 1 },
                    enabled = !effectiveBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(stringResource(R.string.back))
                }
            }
        }
    }
}

@Composable
private fun OnboardingOptionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    highlighted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (highlighted) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
