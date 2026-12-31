package app.ftbtv.feature.mobile.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType

/** The full licence text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenceContent(paragraphs: List<String>, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(FtColors.Background)) {
        TopAppBar(
            title = { Text("Licence") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = FtColors.Background),
        )
        LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(FtSpacing.l), verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
        ) { items(paragraphs) { Text(it, style = FtType.body) } }
    }
}
