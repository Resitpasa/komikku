package eu.kanade.tachiyomi.ocr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * KMK --> Balon OCR sonuç paneli: balon listesi ve dokunma ile seçim/çeviri.
 */
@Composable
fun OcrResultDialog(
    result: BalonOcrManager.OcrResult,
    onDismissRequest: () -> Unit,
    onBalloonClick: (BalonOcrManager.Balloon) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(KMR.strings.ocr_title)) },
        text = {
            if (!result.errorMessage.isNullOrBlank()) {
                Text(text = result.errorMessage)
            } else {
                LazyColumn {
                    items(result.balloons, key = { it.index }) { balloon ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable { onBalloonClick(balloon) },
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = stringResource(KMR.strings.ocr_balloon_number, balloon.index) +
                                        " · (${balloon.left}, ${balloon.top}) - (${balloon.right}, ${balloon.bottom})",
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(text = balloon.text, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(KMR.strings.ocr_close))
            }
        },
    )
}
// KMK <--
