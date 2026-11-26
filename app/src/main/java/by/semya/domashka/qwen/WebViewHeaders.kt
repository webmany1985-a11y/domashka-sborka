package by.semya.domashka.qwen

import android.webkit.WebSettings
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * WebView отправляет с каждым запросом заголовок X-Requested-With с именем приложения. Проверка «я не робот» сайта
 * DeepSeek (AWS WAF) с этим заголовком отдаёт пустую страницу — без картинки, кода на почту не получить (жалоба
 * пользователя 30.10.2026; воспроизведено в Chromium: без заголовка картинка есть, с ним — нет). Пустой список
 * разрешённых адресов — заголовок не отправляется никуда.
 */
fun WebSettings.withoutAppHeader() {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
        WebSettingsCompat.setRequestedWithHeaderOriginAllowList(this, emptySet())
    }
}
