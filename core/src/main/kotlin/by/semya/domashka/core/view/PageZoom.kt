package by.semya.domashka.core.view

/**
 * Масштаб и сдвиг страницы учебника при увеличении (сборка 66, задача 2026-11-13-domashka-bagi-i-proverka-dz,
 * пункт 2: «при увеличении учебник куда-то исчезает из зоны видимости»).
 *
 * Причина исчезновения (до сборки 66): при отрыве последнего пальца от увеличенной страницы Compose отдаёт
 * точку касания «не задана» (NaN — ни одного пальца, прижатого и до, и после события), сдвиг считался из неё и
 * становился NaN — страница уезжала за пределы экрана. Здесь нечисловой ввод не меняет состояния, а сдвиг
 * всегда ограничен краями страницы.
 *
 * [offsetX]/[offsetY] — сдвиг центра страницы от центра рамки в пикселях экрана (как translation у слоя
 * с центром масштабирования посередине).
 */
data class PageZoom(val scale: Float = 1f, val offsetX: Float = 0f, val offsetY: Float = 0f) {
    val zoomed: Boolean get() = scale > ZOOMED_ABOVE

    /** Размеры рамки и картинки в пикселях; картинка вписана в рамку целиком (ContentScale.Fit). */
    data class Frame(val viewW: Float, val viewH: Float, val imageW: Float, val imageH: Float) {
        val valid: Boolean get() = viewW > 0f && viewH > 0f && imageW > 0f && imageH > 0f
        private val fit: Float get() = minOf(viewW / imageW, viewH / imageH)

        /** Наибольший сдвиг по X/Y при масштабе [scale]: край страницы не отходит от края рамки внутрь. */
        fun maxX(scale: Float): Float = maxOf(0f, (imageW * fit * scale - viewW) / 2f)
        fun maxY(scale: Float): Float = maxOf(0f, (imageH * fit * scale - viewH) / 2f)
    }

    /**
     * Шаг жеста: точка [focusX]/[focusY] (в координатах рамки) остаётся под пальцами, масштаб умножается на
     * [zoom], страница сдвигается на [panX]/[panY]. Нечисловые или бесконечные значения, нулевой/отрицательный
     * [zoom], неизвестные размеры — состояние не меняется.
     */
    fun transform(frame: Frame, focusX: Float, focusY: Float, zoom: Float, panX: Float, panY: Float): PageZoom {
        if (!frame.valid) return this
        if (!focusX.isFinite() || !focusY.isFinite() || !zoom.isFinite() || zoom <= 0f || !panX.isFinite() || !panY.isFinite()) return this
        val newScale = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
        if (newScale <= ZOOMED_ABOVE) return PageZoom()
        val cx = frame.viewW / 2f
        val cy = frame.viewH / 2f
        val ratio = newScale / scale
        val rawX = focusX + panX - cx - (focusX - cx - offsetX) * ratio
        val rawY = focusY + panY - cy - (focusY - cy - offsetY) * ratio
        return PageZoom(newScale, clamp(rawX, frame.maxX(newScale)), clamp(rawY, frame.maxY(newScale)))
    }

    /** Двойное касание: увеличенная — вернуть масштаб 1; обычная — увеличить в [DOUBLE_TAP_SCALE] раза у точки касания. */
    fun doubleTap(frame: Frame, x: Float, y: Float): PageZoom =
        if (zoomed) PageZoom() else transform(frame, x, y, DOUBLE_TAP_SCALE / scale, 0f, 0f)

    /** Размер рамки изменился (поворот, панель ответа): сдвиг заново ограничивается краями. */
    fun fit(frame: Frame): PageZoom =
        if (!frame.valid || !zoomed) this else copy(offsetX = clamp(offsetX, frame.maxX(scale)), offsetY = clamp(offsetY, frame.maxY(scale)))

    private fun clamp(v: Float, max: Float): Float = if (v.isFinite()) v.coerceIn(-max, max) else 0f

    companion object {
        const val MIN_SCALE = 1f
        const val MAX_SCALE = 5f
        const val DOUBLE_TAP_SCALE = 2.5f
        /** Масштаб не больше этого — страница не увеличена (погрешность дробей после «увеличить и вернуть»). */
        const val ZOOMED_ABOVE = 1.01f
    }
}
