package eu.kanade.tachiyomi.secret

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * KMK --> Gizli Kasa ekranı: biyometrik/PIN doğrulaması ve gizli içerik yönetimi.
 */
class SecretVaultActivity : FragmentActivity() {

    private var unlocked by mutableStateOf(false)
    private var pinInput by mutableStateOf("")
    private var newPinInput by mutableStateOf("")
    private var message by mutableStateOf("")
    private var mangas by mutableStateOf<List<GizliManga>>(emptyList())
    private var chapters by mutableStateOf<List<GizliBolum>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        SecretVaultManager.init(this)
        unlocked = SecretVaultManager.isUnlocked
        if (!unlocked) {
            requestBiometricUnlock()
        } else {
            loadContent()
        }
        setContent { VaultScreen() }
    }

    override fun onResume() {
        super.onResume()
        unlocked = SecretVaultManager.isUnlocked
        if (unlocked) loadContent()
    }

    override fun onPause() {
        super.onPause()
        SecretVaultManager.lock()
        unlocked = false
    }

    private fun requestBiometricUnlock() {
        SecretVaultManager.authenticate(
            activity = this,
            title = "Gizli Kasa",
            subtitle = "Gizli içerikleri görüntülemek için doğrulayın",
            onSuccess = {
                SecretVaultManager.unlock()
                unlocked = true
                message = ""
                loadContent()
            },
            onFailure = {
                message = "Doğrulama başarısız. PIN ile giriş yapabilirsiniz."
            },
        )
    }

    private fun loadContent() {
        lifecycleScope.launch(Dispatchers.IO) {
            val mangaRepo = Injekt.get<MangaRepository>()
            val chapterRepo = Injekt.get<ChapterRepository>()
            val secretMangas = mangaRepo.getSecretMangas()
            val secretChapters = chapterRepo.getSecretChapters()
            val mangaTitles = mangaRepo.getAll().associate { it.id to it.ogTitle }
            withContext(Dispatchers.Main) {
                mangas = secretMangas.map { GizliManga(it.id, it.ogTitle, it.isSecret, it.isAdultHidden) }
                chapters = secretChapters.map {
                    GizliBolum(
                        id = it.id,
                        mangaId = it.mangaId,
                        mangaTitle = mangaTitles[it.mangaId] ?: "Bilinmeyen manga",
                        name = it.name,
                        isSecret = it.isSecret,
                        isAdultHidden = it.isAdultHidden,
                    )
                }
            }
        }
    }

    private fun removeMangaSecret(id: Long) {
        lifecycleScope.launch(Dispatchers.IO) {
            Injekt.get<MangaRepository>().update(MangaUpdate(id = id, isSecret = false, isAdultHidden = false))
            withContext(Dispatchers.Main) { loadContent() }
        }
    }

    private fun removeChapterSecret(id: Long) {
        lifecycleScope.launch(Dispatchers.IO) {
            Injekt.get<ChapterRepository>().update(ChapterUpdate(id = id, isSecret = false, isAdultHidden = false))
            withContext(Dispatchers.Main) { loadContent() }
        }
    }

    @Composable
    private fun VaultScreen() {
        MaterialTheme {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Gizli Kasa (18+ / Özel Kasa)", style = MaterialTheme.typography.headlineMedium)
                if (!unlocked) {
                    UnlockContent()
                } else {
                    VaultContent()
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { finish() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Ana ekrana dön")
                }
            }
        }
    }

    @Composable
    private fun UnlockContent() {
        Text("Gizli içerikleri açmak için parmak izi, yüz veya cihaz PIN'i kullanın; ya da kasa PIN'inizi girin.")
        if (message.isNotBlank()) {
            Text(message, color = MaterialTheme.colorScheme.error)
        }
        OutlinedTextField(
            value = pinInput,
            onValueChange = { pinInput = it },
            label = { Text("Kasa PIN'i") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    if (SecretVaultManager.hasPin() && SecretVaultManager.verifyPin(pinInput)) {
                        SecretVaultManager.unlock()
                        unlocked = true
                        pinInput = ""
                        message = ""
                        loadContent()
                    } else {
                        message = "PIN hatalı veya henüz PIN ayarlanmadı."
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Text("PIN ile aç")
            }
            OutlinedButton(
                onClick = { requestBiometricUnlock() },
                modifier = Modifier.weight(1f),
            ) {
                Text("Biyometrik / Cihaz PIN")
            }
        }
        if (!SecretVaultManager.hasPin()) {
            Text("İlk kez kullanıyorsanız bir kasa PIN'i belirleyin:")
            OutlinedTextField(
                value = newPinInput,
                onValueChange = { newPinInput = it },
                label = { Text("Yeni PIN (en az 4 rakam)") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Button(
                onClick = {
                    if (newPinInput.length >= 4 && newPinInput.all(Char::isDigit)) {
                        SecretVaultManager.setPin(newPinInput)
                        newPinInput = ""
                        message = "PIN ayarlandı. Şimdi kasa açılabilir."
                    } else {
                        message = "PIN en az 4 rakam olmalıdır."
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("PIN'i ayarla")
            }
        }
    }

    @Composable
    private fun VaultContent() {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Gizli mangalar: ${mangas.size} · Gizli bölümler: ${chapters.size}",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            OutlinedButton(
                onClick = {
                    SecretVaultManager.lock()
                    unlocked = false
                    pinInput = ""
                    requestBiometricUnlock()
                },
            ) {
                Text("Kilitle")
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(mangas, key = { "m${it.id}" }) { item ->
                VaultRow(
                    title = "${item.title} (manga)",
                    detail = gizlilikEtiketi(item.isSecret, item.isAdultHidden),
                    onRemove = { removeMangaSecret(item.id) },
                )
            }
            items(chapters, key = { "c${it.id}" }) { item ->
                VaultRow(
                    title = "${item.mangaTitle} · ${item.name}",
                    detail = gizlilikEtiketi(item.isSecret, item.isAdultHidden),
                    onRemove = { removeChapterSecret(item.id) },
                )
            }
        }
    }

    @Composable
    private fun VaultRow(title: String, detail: String, onRemove: () -> Unit) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = onRemove) {
                Text("Kasadan çıkar")
            }
        }
    }

    private fun gizlilikEtiketi(secret: Boolean, adult: Boolean): String = when {
        secret && adult -> "Gizli Kasa + 18+"
        secret -> "Gizli Kasa"
        adult -> "18+ Gizle"
        else -> ""
    }

    private data class GizliManga(
        val id: Long,
        val title: String,
        val isSecret: Boolean,
        val isAdultHidden: Boolean,
    )

    private data class GizliBolum(
        val id: Long,
        val mangaId: Long,
        val mangaTitle: String,
        val name: String,
        val isSecret: Boolean,
        val isAdultHidden: Boolean,
    )

    companion object {
        fun open(context: Context) {
            context.startActivity(Intent(context, SecretVaultActivity::class.java))
        }

        fun openFromMain(context: Context) {
            val intent = Intent(context, SecretVaultActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
// KMK <--
