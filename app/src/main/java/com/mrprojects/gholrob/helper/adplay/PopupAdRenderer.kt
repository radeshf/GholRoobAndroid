package com.mrprojects.witk.helper.adplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import ir.addata.adplay.presentation.AdCreativeRenderCallbacks
import ir.addata.adplay.presentation.AdCreativeRenderRequest
import ir.addata.adplay.presentation.AdCreativeRenderer
import ir.addata.adplay.presentation.AdPresentationResult
import ir.radesh.basemodule.commons.openLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

private suspend fun decodeBitmap(bytes: ByteArray): Bitmap? =
    withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }

private fun TextView.setTextOrHide(value: String?) {
    text = value.orEmpty()
    isVisible = !value.isNullOrBlank()
}

/** Popup content (image, title, description, action button) rendered into host-owned views. */
class PopupAdRenderer(
    private val overlay: View,            // host-owned dimmed background / dialog root
    private val imageView: ImageView,
    private val tvTitle: TextView,
    private val tvDescription: TextView,
    private val tvButton: TextView,
    private val btnAction: View,
    closeButton: View,
    private val onVisibilityChanged: (Boolean) -> Unit = {},
) : AdCreativeRenderer {

    init {
        closeButton.setOnClickListener { hide() }
    }

    override suspend fun render(
        request: AdCreativeRenderRequest,
        callbacks: AdCreativeRenderCallbacks,
    ): AdPresentationResult {
        val bytes = request.imageBytes ?: return AdPresentationResult.InvalidCreative("Missing image")
        val bitmap = decodeBitmap(bytes)
            ?: return AdPresentationResult.InvalidCreative("Image could not be decoded")

        return withContext(Dispatchers.Main) {
            imageView.setImageBitmap(bitmap)
            tvTitle.setTextOrHide(request.title)
            tvDescription.setTextOrHide(request.description)

            val url = request.clickUrl
            val onClick = if (url != null) View.OnClickListener {
                callbacks.onClickRequested(url)
                overlay.context.openLink(url)
            } else null
            tvButton.text = request.buttonText.orEmpty()
            btnAction.isVisible = onClick != null && !request.buttonText.isNullOrBlank()
            btnAction.setOnClickListener(onClick)
            imageView.setOnClickListener(onClick)

            overlay.isVisible = true
            onVisibilityChanged(true)
            AdPresentationResult.Shown
        }
    }

    override fun hide() {
        overlay.isVisible = false
        imageView.setImageDrawable(null)
        btnAction.setOnClickListener(null)
        imageView.setOnClickListener(null)
        onVisibilityChanged(false)
    }
}

/** PopupButton: shows the button image; tapping it asks the SDK to open the related popup. */
class PopupButtonAdRenderer(
    private val container: View,
    private val imageView: ImageView,
    private val captionView: TextView? = null,
) : AdCreativeRenderer {

    override suspend fun render(
        request: AdCreativeRenderRequest,
        callbacks: AdCreativeRenderCallbacks,
    ): AdPresentationResult {
        val relatedId = request.relatedPopupId
            ?: return AdPresentationResult.InvalidCreative("Missing related popup id")
        val bytes = request.imageBytes ?: return AdPresentationResult.InvalidCreative("Missing image")
        val bitmap = decodeBitmap(bytes)
            ?: return AdPresentationResult.InvalidCreative("Image could not be decoded")

        return withContext(Dispatchers.Main) {
            imageView.setImageBitmap(bitmap)
            captionView?.setTextOrHide(request.buttonText)
            container.setOnClickListener { callbacks.onRelatedPopupRequested(relatedId) }
            container.isVisible = true
            AdPresentationResult.Shown
        }
    }

    override fun hide() {
        container.isVisible = false
        container.setOnClickListener(null)
        imageView.setImageDrawable(null)
    }
}