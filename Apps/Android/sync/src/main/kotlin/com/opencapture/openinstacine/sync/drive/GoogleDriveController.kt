package com.opencapture.openinstacine.sync.drive

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opencapture.opencine.appkit.MonitorDeliveryAdmission
import com.opencapture.opencine.appkit.MonitorDeliveryInternetService
import com.opencapture.opencine.appkit.MonitorDeliveryPreparedRequest
import com.opencapture.opencine.appkit.MonitorDeliveryProject
import com.opencapture.opencine.appkit.MonitorDeliveryProjectListing
import com.opencapture.opencine.appkit.MonitorDeliveryRemoteFacts
import com.opencapture.opencine.appkit.MonitorDeliveryRemotePresentation
import com.opencapture.opencine.appkit.MonitorDeliveryRemoteRun
import com.opencapture.opencine.appkit.MonitorDeliveryRemoteService
import com.opencapture.opencine.appkit.MonitorDeliveryUploadHistory
import com.opencapture.opencine.vocabulary.MediaFile
import com.opencapture.opencine.vocabulary.MediaHTTP
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class GoogleDriveConnectionState { UNCONFIGURED, SIGNED_OUT, AUTHORIZING, CONNECTED, ERROR }

/**
 * The Android Google Drive owner: sign-in, token refresh, folder listing, resumable upload,
 * upload history and the camera-network hop. Tokens stay in the Keystore store.
 */
class GoogleDriveController(
    context: Context,
    private val secrets: GoogleDriveSecretStore = AndroidGoogleDriveSecretStore(context),
    private val history: GoogleDriveUploadHistory = GoogleDriveUploadHistory(context),
    private val http: GoogleDriveHttp = GoogleDriveHttp(),
    private val reachability: GoogleDriveReachability = AndroidGoogleDriveReachability(context),
    hopCamera: GoogleDriveCameraHop,
    borrowed: () -> Boolean,
    private val cameraId: () -> String?,
    private val scope: CoroutineScope,
    private val authorizer: GoogleDriveAuthorizer = AndroidGoogleDriveAuthorizer(secrets),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val configured: () -> Boolean = { GoogleDriveConfig.isConfigured(context) },
) {
    var hostActivity: Activity? = null
    private val appContext = context.applicationContext
    private val hop = GoogleDriveHop(reachability, hopCamera, borrowed)
    private val destinationPrefs = appContext.getSharedPreferences(DESTINATION_PREFS, Context.MODE_PRIVATE)

    var connectionState by mutableStateOf(initialState())
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var accountEmail by mutableStateOf(secrets.load().token?.accountEmail)
        private set
    var folders by mutableStateOf<List<GoogleDriveFolder>>(emptyList())
        private set
    var selectedFolder by mutableStateOf(savedFolder())
        private set
    var accountRevision by mutableStateOf(UUID.randomUUID())
        private set

    val isConfigured: Boolean get() = configured()
    val isConnected: Boolean get() = connectionState == GoogleDriveConnectionState.CONNECTED && secrets.load().token != null

    fun refresh() {
        connectionState = when {
            !isConfigured -> GoogleDriveConnectionState.UNCONFIGURED
            secrets.load().token != null -> GoogleDriveConnectionState.CONNECTED
            connectionState == GoogleDriveConnectionState.AUTHORIZING -> GoogleDriveConnectionState.AUTHORIZING
            else -> GoogleDriveConnectionState.SIGNED_OUT
        }
        accountEmail = secrets.load().token?.accountEmail
        selectedFolder = savedFolder()
    }

    suspend fun signIn(activity: Activity) {
        refresh()
        if (!isConfigured) {
            fail("Google Drive isn't configured in this Android build.")
            return
        }
        if (!requireOnline()) return
        connectionState = GoogleDriveConnectionState.AUTHORIZING
        errorMessage = null
        try {
            applyGrant(authorizer.authorize(activity))
        } catch (_: GoogleDriveBrowserStarted) {
            connectionState = GoogleDriveConnectionState.AUTHORIZING
        } catch (_: GoogleDriveResolutionStarted) {
            connectionState = GoogleDriveConnectionState.AUTHORIZING
        } catch (error: Exception) {
            fail(error.message ?: "Google sign-in failed.")
        }
    }

    suspend fun completeResolution(activity: Activity, data: android.content.Intent?) {
        try {
            applyGrant(AndroidGoogleDriveAuthorizer.resolutionResult(data, activity, clock))
        } catch (error: Exception) {
            fail(error.message ?: "Google sign-in failed.")
        }
    }

    suspend fun completeRedirect(callbackUri: String) {
        val pending = secrets.load().pending
        if (pending == null || pending.redirectUri != GoogleDriveConfig.REDIRECT_URI) {
            fail("Google Drive sign-in expired. Start it again.")
            return
        }
        if (clock() - pending.createdAtEpochMillis !in 0..GoogleDriveConfig.MAX_PENDING_AUTH_AGE_MILLIS) {
            secrets.clearPending()
            fail("Google Drive sign-in expired. Start it again.")
            return
        }
        val code = GoogleDrivePkce.parseRedirect(callbackUri, pending.redirectUri, pending.state)
        secrets.clearPending()
        if (code == null) {
            fail("Google Drive sign-in could not verify this redirect. Start it again.")
            return
        }
        val clientId = GoogleDriveConfig.webClientId()
        if (clientId.isEmpty()) {
            fail("Google Drive isn't configured in this Android build.")
            return
        }
        if (!requireOnline()) return
        try {
            val token = withContext(Dispatchers.IO) {
                http.exchangeCode(clientId, code, pending.verifier, pending.redirectUri)
            }
            storeToken(token, email = null)
        } catch (error: Exception) {
            fail(error.message ?: "Google sign-in could not finish.")
        }
    }

    fun signOut() {
        secrets.clearAll()
        history.clear()
        destinationPrefs.edit().clear().apply()
        folders = emptyList()
        selectedFolder = null
        accountEmail = null
        accountRevision = UUID.randomUUID()
        errorMessage = null
        connectionState = if (isConfigured) GoogleDriveConnectionState.SIGNED_OUT else GoogleDriveConnectionState.UNCONFIGURED
    }

    suspend fun loadFolders() {
        val token = accessToken() ?: return
        try {
            val listed = withContext(Dispatchers.IO) { http.listFolders(token) }
            val ensured = if (listed.none { it.name == GoogleDriveConfig.DEFAULT_FOLDER }) {
                listed + withContext(Dispatchers.IO) { http.ensureDefaultFolder(token) }
            } else listed
            folders = ensured.sortedBy { it.name.lowercase() }
            if (selectedFolder == null) selectFolder(ensured.first { it.name == GoogleDriveConfig.DEFAULT_FOLDER })
        } catch (error: Exception) {
            errorMessage = error.message ?: "Couldn't load Google Drive folders."
        }
    }

    suspend fun createFolder(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val token = accessToken() ?: return
        try {
            val created = withContext(Dispatchers.IO) { http.createFolder(token, trimmed) }
            folders = (folders + created).distinctBy { it.id }.sortedBy { it.name.lowercase() }
            selectFolder(created)
        } catch (error: Exception) {
            errorMessage = error.message ?: "Couldn't create the Google Drive folder."
        }
    }

    fun selectFolder(folder: GoogleDriveFolder) {
        selectedFolder = folder
        destinationPrefs.edit().putString(FOLDER_ID, folder.id).putString(FOLDER_NAME, folder.name).apply()
    }

    fun remoteService(): MonitorDeliveryRemoteService<GoogleDriveFolder, List<GoogleDriveFolder>, GoogleDriveInternetLease> =
        MonitorDeliveryRemoteService(
            presentation = MonitorDeliveryRemotePresentation(GoogleDriveConfig.DISPLAY_NAME, GoogleDriveConfig.UPLOAD_CAPTION),
            observe = {
                refresh()
                MonitorDeliveryRemoteFacts(
                    configured = isConfigured,
                    connected = isConnected,
                    onCameraNetwork = hop.onCameraNetwork(),
                    savedProjectID = selectedFolder?.id,
                    savedProjectName = selectedFolder?.name,
                )
            },
            load = {
                loadFolders()
                val listing = folders.ifEmpty { listOfNotNull(selectedFolder) }
                MonitorDeliveryProjectListing(listing, listing.map(::projectValue))
            },
            create = { name, _ ->
                createFolder(name)
                selectedFolder?.let(::projectValue)
                    ?: throw GoogleDriveException("Google Drive created a folder without an upload destination.")
            },
            persist = { project, _ -> selectFolder(project.payload) },
            internet = MonitorDeliveryInternetService(
                needsHop = hop::needsHop,
                begin = {
                    val busy = hop.lease != null
                    hop.claim() ?: if (busy) null else throw GoogleDriveException("Camera route is no longer available.")
                },
                owns = hop::owns,
                wait = { lease -> hop.leave(lease) && hop.waitForInternet(lease) },
                restoreEntered = { lease -> hop.restore(lease) },
                restore = { lease -> scope.launch { hop.restore(lease) } },
            ),
            transfer = hop::transfer,
            skipsUploaded = true,
        )

    fun remoteRun(
        request: MonitorDeliveryPreparedRequest<*, *, GoogleDriveFolder, List<GoogleDriveFolder>, GoogleDriveInternetLease>,
    ): MonitorDeliveryRemoteRun<MediaFile>? {
        val folder = request.project?.payload ?: selectedFolder ?: return null
        val revision = accountRevision
        val admission = MonitorDeliveryAdmission { accountRevision == revision && isConnected }
        return MonitorDeliveryRemoteRun(
            progressCaption = GoogleDriveConfig.UPLOAD_CAPTION,
            upload = { file, local, report -> upload(file, local, folder, admission, report) },
            history = MonitorDeliveryUploadHistory(
                wasUploaded = { file -> history.wasUploaded(identity(file)) },
                recordUploaded = { file -> history.recordUploaded(identity(file)) },
            ),
            reupload = request.configuration?.forceReupload == true,
            admission = admission,
            routeNote = { hop.routeNote },
        )
    }

    suspend fun uploadLocal(file: File, filename: String, report: (Double) -> Unit) {
        val folder = selectedFolder ?: throw GoogleDriveException("Pick a Google Drive folder first.")
        if (!requireOnline()) throw GoogleDriveException(errorMessage ?: "Google Drive needs the internet.")
        val token = accessToken() ?: throw GoogleDriveException("Sign in to Google Drive first.")
        withContext(Dispatchers.IO) {
            http.upload(token, folder.id, file, filename, MediaHTTP.playbackMIMEType(filename), report)
        }
    }

    private suspend fun upload(
        file: MediaFile,
        local: File,
        folder: GoogleDriveFolder,
        admission: MonitorDeliveryAdmission,
        report: (Double) -> Unit,
    ) {
        if (!admission.isCurrent()) throw GoogleDriveException("Google Drive sign-in changed. Start the upload again.")
        if (!requireOnline()) throw GoogleDriveException(errorMessage ?: "Google Drive needs the internet.")
        val token = accessToken() ?: throw GoogleDriveException("Sign in to Google Drive first.")
        withContext(Dispatchers.IO) {
            http.upload(token, folder.id, local, file.filename, MediaHTTP.playbackMIMEType(local.name), report)
        }
    }

    private suspend fun applyGrant(grant: GoogleDriveAuthGrant) {
        // Play Services access tokens last about an hour. A server auth code needs a backend
        // secret this app does not hold, so the access token is stored and silently renewed.
        val stored = when {
            !grant.accessToken.isNullOrBlank() -> GoogleDriveStoredToken(
                accessToken = grant.accessToken,
                refreshToken = secrets.load().token?.refreshToken,
                expiresAtEpochMillis = grant.expiresAtEpochMillis,
                accountEmail = grant.email ?: secrets.load().token?.accountEmail,
            )
            else -> throw GoogleDriveException("Google sign-in returned no Drive access.")
        }
        secrets.saveToken(stored)
        secrets.clearPending()
        accountEmail = stored.accountEmail ?: withContext(Dispatchers.IO) {
            runCatching { http.accountEmail(stored.accessToken) }.getOrNull()
        }?.also { email ->
            secrets.saveToken(stored.copyEmail(email))
        }
        accountRevision = UUID.randomUUID()
        connectionState = GoogleDriveConnectionState.CONNECTED
        errorMessage = null
        loadFolders()
    }

    private suspend fun storeToken(response: GoogleDriveTokenResponse, email: String?) {
        val token = GoogleDriveStoredToken(
            accessToken = response.accessToken,
            refreshToken = response.refreshToken ?: secrets.load().token?.refreshToken,
            expiresAtEpochMillis = clock() + response.expiresInSeconds * 1000L,
            accountEmail = email,
        )
        secrets.saveToken(token)
        accountEmail = email ?: withContext(Dispatchers.IO) {
            runCatching { http.accountEmail(token.accessToken) }.getOrNull()
        }
        accountEmail?.let { secrets.saveToken(token.copyEmail(it)) }
        accountRevision = UUID.randomUUID()
        connectionState = GoogleDriveConnectionState.CONNECTED
        errorMessage = null
        loadFolders()
    }

    private suspend fun accessToken(): String? {
        val stored = secrets.load().token ?: run {
            fail("Sign in to Google Drive first.")
            return null
        }
        if (stored.expiresAtEpochMillis - clock() > 60_000L) return stored.accessToken
        val refresh = stored.refreshToken
        val clientId = GoogleDriveConfig.webClientId()
        if (refresh.isNullOrBlank() || clientId.isEmpty()) {
            if (stored.expiresAtEpochMillis > clock()) return stored.accessToken
            val activity = hostActivity
            if (activity != null && GoogleDriveConfig.playServicesAvailable(activity)) {
                return try {
                    applyGrant(withContext(Dispatchers.Main) { authorizer.authorize(activity) })
                    secrets.load().token?.accessToken
                } catch (_: GoogleDriveBrowserStarted) {
                    fail("Your Google Drive session expired. Sign in again.")
                    null
                } catch (_: GoogleDriveResolutionStarted) {
                    fail("Your Google Drive session expired. Sign in again.")
                    null
                } catch (error: Exception) {
                    fail(error.message ?: "Your Google Drive session expired. Sign in again.")
                    null
                }
            }
            fail("Your Google Drive session expired. Sign in again.")
            return null
        }
        return try {
            val refreshed = withContext(Dispatchers.IO) { http.refresh(clientId, refresh) }
            storeToken(refreshed.copyRefresh(refresh), stored.accountEmail)
            secrets.load().token?.accessToken
        } catch (error: Exception) {
            fail(error.message ?: "Your Google Drive session expired. Sign in again.")
            null
        }
    }

    private fun requireOnline(): Boolean = when (reachability.state()) {
        GoogleDriveNetworkState.ONLINE -> true
        GoogleDriveNetworkState.CAMERA_ACCESS_POINT -> {
            errorMessage = "Google Drive needs the internet. Hop off the camera's Wi-Fi first."
            false
        }
        GoogleDriveNetworkState.OFFLINE -> {
            errorMessage = "Google Drive needs a validated internet connection."
            false
        }
    }

    private fun fail(message: String) {
        errorMessage = message
        connectionState = if (!isConfigured) GoogleDriveConnectionState.UNCONFIGURED
        else if (secrets.load().token != null) GoogleDriveConnectionState.CONNECTED
        else GoogleDriveConnectionState.ERROR
    }

    private fun initialState() = when {
        !configured() -> GoogleDriveConnectionState.UNCONFIGURED
        secrets.load().token != null -> GoogleDriveConnectionState.CONNECTED
        else -> GoogleDriveConnectionState.SIGNED_OUT
    }

    private fun savedFolder(): GoogleDriveFolder? {
        val id = destinationPrefs.getString(FOLDER_ID, null) ?: return null
        val name = destinationPrefs.getString(FOLDER_NAME, null) ?: return null
        return GoogleDriveFolder(id, name)
    }

    private fun identity(file: MediaFile) = history.identity(cameraId(), file.id, file.sizeBytes)

    private fun projectValue(folder: GoogleDriveFolder) =
        MonitorDeliveryProject(folder.id, folder.name, uploadable = true, payload = folder)

    private fun GoogleDriveStoredToken.copyEmail(email: String) =
        GoogleDriveStoredToken(accessToken, refreshToken, expiresAtEpochMillis, email)

    private fun GoogleDriveTokenResponse.copyRefresh(refresh: String) =
        GoogleDriveTokenResponse(accessToken, refreshToken ?: refresh, expiresInSeconds)

    private companion object {
        const val DESTINATION_PREFS = "openinstacine.google-drive.destination"
        const val FOLDER_ID = "folderId"
        const val FOLDER_NAME = "folderName"
    }
}
