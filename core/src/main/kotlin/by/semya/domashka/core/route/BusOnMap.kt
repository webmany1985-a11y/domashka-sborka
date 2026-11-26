package by.semya.domashka.core.route

/**
 * Кнопка «Где 311?» (сборка 67, просьба пользователя 13.11.2026): на карте нужен сам автобус в движении, а не
 * маршрут. Яндекс показывает автобусы линии только на приближенной карте и только в видимой её части — проверено
 * 13.11.2026 по странице линии: на масштабе 12 запроса автобусов нет совсем, с масштаба [ZOOM] страница запрашивает
 * их для видимой области (`getVehiclesInfoWithRegion …&ll=…&spn=…`). Страница линии без `ll`/`z` показывает весь
 * маршрут целиком — на таком масштабе автобусов не видно. Поэтому линия открывается сразу приближенной к остановке
 * посадки: туда автобус и едет, подъезжающий виден на карте.
 */
object BusOnMap {
    /** Наименьшее приближение, на котором Яндекс рисует автобусы (проверено: 14 и 15 — да, 12 — нет). */
    const val ZOOM = 14

    /** Карта у найденного автобуса (сборка 68): ближе, чтобы автобус и улица вокруг были хорошо видны. */
    const val BUS_ZOOM = 15

    /** Размер невидимого окна поиска автобуса, px: на масштабе [ZOOM] это ≈11×11 км вокруг остановки. */
    const val FINDER_PX = 2000

    /**
     * Адрес страницы линии [line] (`/maps/…/routes/bus_311/…/`, из карточки остановки) с картой у точки [lat], [lon]
     * и приближением [ZOOM]. Прежние `ll`, `z`, `tab` из адреса убираются. Нет линии — null; нет точки — линия с
     * приближением без центра (лучше, чем весь маршрут мелко).
     */
    fun url(line: String, lat: Double?, lon: Double?, zoom: Int = ZOOM): String? {
        if (line.isBlank() || !line.startsWith("/")) return null
        val path = line.substringBefore('#')
        val base = path.substringBefore('?')
        val keep = path.substringAfter('?', "").split('&')
            .filter { it.isNotEmpty() && it.substringBefore('=') !in setOf("ll", "z", "tab", "spn") }
        val params = ArrayList(keep)
        if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
            params += "ll=" + String.format(java.util.Locale.ROOT, "%.6f%%2C%.6f", lon, lat)
        }
        params += "z=$zoom"
        return "https://yandex.by$base?" + params.joinToString("&")
    }
}
