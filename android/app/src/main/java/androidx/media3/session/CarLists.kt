package androidx.media3.session

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

/**
 * Tells everybody who looks at a list that it changed. Media3 leaves out whoever connects with Android's own MediaBrowser, because it never
 * learns what those are looking at. The part of it that does know is reached only from this package.
 */
@OptIn(UnstableApi::class)
fun MediaLibraryService.MediaLibrarySession.listChanged(id: String, size: Int) {
    for (c in connectedControllers) if (c.controllerVersion != MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION) notifyChildrenChanged(c, id, size, null)
    impl.legacyBrowserService?.notifyChildrenChanged(id)
}
