package net.programmierecke.radiodroid2

import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import androidx.core.view.MenuItemCompat
import androidx.mediarouter.app.MediaRouteActionProvider
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import androidx.preference.PreferenceManager
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.*
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.images.WebImage
import net.programmierecke.radiodroid2.cast.CastAwareActivity
import net.programmierecke.radiodroid2.cast.CastRoute
import net.programmierecke.radiodroid2.service.PauseReason
import net.programmierecke.radiodroid2.service.PlayerServiceUtil

private sealed class CastState {
    abstract fun setActivity(activity: CastAwareActivity?)

    abstract fun onPause()
    abstract fun onResume()

    abstract fun onSessionStarted(session: Session)
    abstract fun onSessionResumed(session: Session)
    abstract fun onSessionLost()

    abstract fun play(title: String, url: String, iconurl: String?)
}

private object CastUnavailable : CastState() {
    private const val TAG = "CastUnavailable"
    override fun setActivity(activity: CastAwareActivity?) {
    }

    override fun onPause() {
    }

    override fun onResume() {
    }

    override fun onSessionStarted(session: Session) {
        Log.e(TAG, "onSessionStarted: Illegal operation")
    }

    override fun onSessionResumed(session: Session) {
        Log.e(TAG, "onSessionResumed: Illegal operation")
    }

    override fun onSessionLost() {
        Log.e(TAG, "onSessionLost: Illegal operation")
    }

    override fun play(title: String, url: String, iconurl: String?) {
        Log.e(TAG, "play: Illegal operation")
    }
}

private class PendingCast(val title: String, val url: String, val iconUrl: String?)

private class CastAvailable(val castContext: CastContext,
                            val sessionManager: SessionManager,
                            val sessionManagerListener: SessionManagerListener<Session>,
                            var castSession: CastSession?) : CastState() {
    private var activity: CastAwareActivity? = null
    var pendingCast: PendingCast? = null

    override fun setActivity(activity: CastAwareActivity?) {
        this.activity = activity
    }

    override fun onPause() {
        sessionManager.removeSessionManagerListener(sessionManagerListener)
        castSession = null
    }

    override fun onResume() {
        sessionManager.addSessionManagerListener(sessionManagerListener)
        castSession = sessionManager.currentCastSession
    }

    override fun onSessionStarted(session: Session) {
        castSession = sessionManager.currentCastSession

        invalidateOptions()

        val pending = pendingCast
        pendingCast = null

        if (pending != null) {
            if (PlayerServiceUtil.isPlaying()) {
                PlayerServiceUtil.pause(PauseReason.USER)
            }
            play(pending.title, pending.url, pending.iconUrl)
        } else if (PlayerServiceUtil.isPlaying()) {
            PlayerServiceUtil.pause(PauseReason.USER)

            val station = PlayerServiceUtil.getCurrentStation() ?: return
            play(station.Name, station.playableUrl, station.IconUrl)
        }
    }

    override fun onSessionResumed(session: Session) {
        castSession = sessionManager.currentCastSession

        invalidateOptions()
    }

    override fun onSessionLost() {
        castSession = null

        invalidateOptions()
    }

    override fun play(title: String, url: String, iconurl: String?) {
        val movieMetadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK)
        movieMetadata.putString(MediaMetadata.KEY_TITLE, title)
        movieMetadata.addImage(WebImage(Uri.parse(iconurl)))

        val mediaInfo = MediaInfo.Builder(url)
                .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
                .setContentType("audio/ogg")
                .setMetadata(movieMetadata)
                .build()

        val mediaLoadRequestData = MediaLoadRequestData.Builder()
                .setMediaInfo(mediaInfo)
                .setAutoplay(true)
                .build()
        castSession?.remoteMediaClient?.load(mediaLoadRequestData)
    }

    private fun invalidateOptions() {
        activity?.invalidateOptionsMenuForCast()
    }
}

public class CastHandler {

    companion object {
        private const val TAG = "CastHandler"
    }

    private var castState: CastState = CastUnavailable

    private var appContext: Context? = null

    private var routeDiscoveryCallback: MediaRouter.Callback? = null

    val isReal: Boolean
        get() = true

    val isCastAvailable: Boolean
        get() = castState is CastAvailable

    val isCastSessionAvailable: Boolean
        get() = (castState as? CastAvailable)?.castSession != null

    fun onCreate(context: Context) {
        appContext = context.applicationContext

        if (castState is CastAvailable) {
            Log.i(TAG, "Cast already initialized, skipping.")
            return
        }

        try {
            val googleAPI = GoogleApiAvailability.getInstance()
            val result = googleAPI.isGooglePlayServicesAvailable(context)

            Log.i(TAG, "Google Play Services availability result: $result (SUCCESS=${ConnectionResult.SUCCESS})")

            if (result == ConnectionResult.SUCCESS) {
                Log.i(TAG, "Google Play Services available, trying to initialize CastContext...")
                val castContext = CastContext.getSharedInstance(context)
                Log.i(TAG, "CastContext initialized successfully. CastState: ${castContext.castState}")
                val castState = CastAvailable(
                        castContext = castContext,
                        sessionManager = castContext.sessionManager,
                        sessionManagerListener = SessionManagerListenerImpl(),
                        castSession = null
                )

                castState.sessionManager.addSessionManagerListener(castState.sessionManagerListener)

                this.castState = castState
                Log.i(TAG, "Cast initialized successfully.")
            } else {
                Log.w(TAG, "Google Play Services not available (result=$result), Cast will not be available.")
                val errorString = googleAPI.getErrorString(result)
                Log.w(TAG, "Google Play Services error: $errorString")
            }
        } catch (e: IllegalStateException) {
            Log.e(TAG, "CastContext initialization failed (IllegalStateException): ${e.message}")
            e.printStackTrace()
        } catch (e: Exception) {
            Log.e(TAG, "CastContext initialization failed: ${e.javaClass.simpleName}: ${e.message}")
            e.printStackTrace()
        }
    }

    fun setActivity(activity: CastAwareActivity?) {
        castState.setActivity(activity)
    }

    private inline fun <T, reified S : T> sealedIf(sealedInstance: T, block: (S) -> Unit): Any? {
        return (sealedInstance as? S)?.also(block)
    }

    fun onPause() {
        castState.onPause()
    }

    fun onResume() {
        castState.onResume()
    }

    fun getRouteItem(context: Context, menu: Menu): MenuItem {
        val menuItem = CastButtonFactory.setUpMediaRouteButton(context,
                menu,
                R.id.media_route_menu_item)

        // 让投屏按钮始终显示在工具栏：即使当前网络没有投屏设备也显示（置灰），
        // 避免按钮"消失"让用户误以为功能未启用，与主流播放器体验一致。
        // CastButtonFactory.setUpMediaRouteButton 内部仅在特定条件下才自动
        // setAlwaysVisible(true)，这里显式保证按钮始终可见。
        val showCast = PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("toolbar_show_cast", true)
        if (showCast) {
            val provider = MenuItemCompat.getActionProvider(menuItem) as? MediaRouteActionProvider
            provider?.setAlwaysVisible(true)
        }

        return menuItem
    }

    fun playRemote(title: String, url: String, iconurl: String?) {
        Log.i(TAG, title)

        castState.play(title, url, iconurl)
    }

    private fun buildCastSelector(ctx: Context): MediaRouteSelector {
        return MediaRouteSelector.Builder()
                .addControlCategory(CastMediaControlIntent.categoryForCast(ctx.getString(R.string.app_id)))
                .build()
    }

    /**
     * 统一设备面板打开时启动 Cast 路由发现（否则 getRoutes() 不会主动扫描）。
     */
    fun startCastDiscovery() {
        val ctx = appContext ?: return
        if (castState !is CastAvailable || routeDiscoveryCallback != null) {
            return
        }
        val callback = object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) {
                super.onRouteAdded(router, route)
            }
        }
        routeDiscoveryCallback = callback
        MediaRouter.getInstance(ctx).addCallback(buildCastSelector(ctx), callback,
                MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY or MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
    }

    fun stopCastDiscovery() {
        val ctx = appContext ?: return
        val callback = routeDiscoveryCallback ?: return
        routeDiscoveryCallback = null
        MediaRouter.getInstance(ctx).removeCallback(callback)
    }

    /**
     * 统一设备面板用：当前网络中可用的 Cast 设备。
     */
    fun getAvailableCastRoutes(): List<CastRoute> {
        val ctx = appContext ?: return emptyList()
        if (castState !is CastAvailable) {
            return emptyList()
        }
        return MediaRouter.getInstance(ctx).routes
                .filter { it.matchesSelector(buildCastSelector(ctx)) && it.isEnabled && !it.isDefault }
                .map { CastRoute(it.id, it.name.toString()) }
    }

    /**
     * 选中指定 Cast 路由并播放给定流地址；会话建立后由 pendingCast 触发实际加载。
     */
    fun playOnRoute(routeId: String, title: String, url: String, iconUrl: String?): Boolean {
        val state = castState as? CastAvailable ?: return false
        if (state.castSession != null) {
            playRemote(title, url, iconUrl)
            return true
        }
        val ctx = appContext ?: return false
        val route = MediaRouter.getInstance(ctx).routes.firstOrNull { it.id == routeId } ?: return false
        state.pendingCast = PendingCast(title, url, iconUrl)
        MediaRouter.getInstance(ctx).selectRoute(route)
        return true
    }

    fun stopCasting() {
        val state = castState as? CastAvailable ?: return
        state.pendingCast = null
        state.sessionManager.endCurrentSession(true)
    }

    inner class SessionManagerListenerImpl : SessionManagerListener<Session> {
        override fun onSessionStarting(session: Session) {
            Log.i(TAG, "onSessionStarting")
        }

        override fun onSessionStarted(session: Session, sessionId: String) {
            Log.i(TAG, "onSessionStarted")

            castState.onSessionStarted(session)
        }

        override fun onSessionStartFailed(session: Session, i: Int) {
            Log.i(TAG, "onSessionStartFailed")
            (castState as? CastAvailable)?.pendingCast = null
        }

        override fun onSessionEnding(session: Session) {
            Log.i(TAG, "onSessionEnding")
        }

        override fun onSessionResumed(session: Session, wasSuspended: Boolean) {
            Log.i(TAG, "onSessionResuming")

            castState.onSessionResumed(session)
        }

        override fun onSessionResumeFailed(session: Session, i: Int) {
            Log.i(TAG, "onSessionResumeFailed")

            castState.onSessionLost()
        }

        override fun onSessionSuspended(session: Session, i: Int) {
            Log.i(TAG, "onSessionSuspended")

            castState.onSessionLost()
        }

        override fun onSessionEnded(session: Session, error: Int) {
            Log.i(TAG, "onSessionEnded")

            castState.onSessionLost()
        }

        override fun onSessionResuming(session: Session, s: String) {
            Log.i(TAG, "onSessionResuming")
        }
    }
}