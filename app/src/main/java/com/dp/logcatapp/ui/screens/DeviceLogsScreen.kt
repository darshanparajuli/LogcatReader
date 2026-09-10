package com.dp.logcatapp.ui.screens

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.WorkerThread
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction.Press
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.ViewCompact
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dp.logcat.Filter
import com.dp.logcat.Log
import com.dp.logcat.LogcatSession
import com.dp.logcat.LogcatSession.RecordingFileInfo
import com.dp.logcat.LogcatUtil
import com.dp.logcatapp.R
import com.dp.logcatapp.db.FilterInfo
import com.dp.logcatapp.db.LogcatReaderDatabase
import com.dp.logcatapp.db.RegexEnabledFilterType
import com.dp.logcatapp.db.SavedLogInfo
import com.dp.logcatapp.searchlogs.HitIndex
import com.dp.logcatapp.searchlogs.SearchHitKey
import com.dp.logcatapp.searchlogs.SearchResult
import com.dp.logcatapp.searchlogs.SearchResult.SearchHit
import com.dp.logcatapp.searchlogs.searchLogs
import com.dp.logcatapp.services.LogcatService
import com.dp.logcatapp.services.LogcatService.LogcatSessionStatus
import com.dp.logcatapp.services.getService
import com.dp.logcatapp.ui.MainActivityViewModel
import com.dp.logcatapp.ui.common.CopyLogClipboardBottomSheet
import com.dp.logcatapp.ui.common.LOGCAT_DIR
import com.dp.logcatapp.ui.common.LogsList
import com.dp.logcatapp.ui.common.LogsListStyle
import com.dp.logcatapp.ui.common.MaybeShowPermissionRequiredDialog
import com.dp.logcatapp.ui.common.SearchLogsTopBar
import com.dp.logcatapp.ui.common.SnapScrollFab
import com.dp.logcatapp.ui.common.ToggleableLogItem
import com.dp.logcatapp.ui.common.WithTooltip
import com.dp.logcatapp.ui.theme.AppTypography
import com.dp.logcatapp.util.AppInfo
import com.dp.logcatapp.util.SettingsPrefKeys
import com.dp.logcatapp.util.ShareUtils
import com.dp.logcatapp.util.getDefaultSharedPreferences
import com.dp.logcatapp.util.mutableFixedCircularBuffer
import com.dp.logcatapp.util.rememberAppInfoByUidMap
import com.dp.logcatapp.util.rememberBooleanSharedPreference
import com.dp.logcatapp.util.rememberIntSharedPreference
import com.dp.logcatapp.util.rememberStringSetSharedPreference
import com.dp.logcatapp.util.rememberStringSharedPreference
import com.dp.logcatapp.util.showToast
import com.dp.logcatapp.util.toRegexOrNull
import com.dp.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted.Companion.Eagerly
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

private const val TAG = "HomeScreen"
private const val SNAP_SCROLL_HIDE_DELAY_MS = 2000L
private const val COMPACT_VIEW_KEY = "device_logs_compact_view_key"
private const val ENABLED_LOG_ITEMS_KEY = "toggleable_log_items_pref_key"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceLogsScreen(
  modifier: Modifier,
  onShowFiltersScreen: (PrepopulateFilterInfo?) -> Unit,
  onShowSavedLogsScreen: () -> Unit,
  onShowSettingsScreen: () -> Unit,
  onShowSavedLogsViewerScreen: (Uri) -> Unit,
  onNavBack: () -> Unit,
) {
  val viewModel = viewModel<DeviceLogsViewModel>()
  val context = LocalContext.current
  val coroutineScope = rememberCoroutineScope()
  val focusManager = LocalFocusManager.current

  val appInfoMap by rememberUpdatedState(rememberAppInfoByUidMap())
  val lazyListState = rememberLazyListState()

  var snapToBottom by rememberSaveable { mutableStateOf(true) }

  val snapToTopInteractionSource = remember { MutableInteractionSource() }
  val snapToBottomInteractionSource = remember { MutableInteractionSource() }
  var showScrollSnapperFabs by remember { mutableStateOf(false) }

  var compactViewPreference by rememberBooleanSharedPreference(
    key = COMPACT_VIEW_KEY,
    default = false,
  )
  var toggleableLogItemsPref by rememberStringSetSharedPreference(
    key = ENABLED_LOG_ITEMS_KEY,
    default = ToggleableLogItem.entries.map { it.ordinal.toString() }.toSet(),
  )
  val filterOnSearch by rememberBooleanSharedPreference(
    key = SettingsPrefKeys.General.KEY_FILTER_ON_SEARCH,
    default = SettingsPrefKeys.General.Default.KEY_FILTER_ON_SEARCH,
  )

  val maxLogs by rememberIntSharedPreference(
    key = SettingsPrefKeys.Logcat.KEY_MAX_LOGS,
    default = SettingsPrefKeys.Logcat.Default.MAX_LOGS,
  )

  val logsState = remember {
    mutableFixedCircularBuffer<Log>(capacity = maxLogs)
  }

  val launcher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
  ) { granted ->
    if (!granted) {
      // TODO: show help text regarding why we need notifications permission.
    }
    viewModel.startService(context)
  }

  LaunchedEffect(viewModel, launcher) {
    if (Build.VERSION.SDK_INT >= 33) {
      launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      viewModel.startService(context)
    }
  }

  LaunchedEffect(Unit) {
    snapshotFlow { maxLogs }
      .drop(1)
      .collect { newCapacity ->
        logsState.changeCapacity(newCapacity)
      }
  }

  var logcatPaused by remember { mutableStateOf(false) }
  var showDropDownMenu by remember { mutableStateOf(false) }

  var showSearchBar by rememberSaveable { mutableStateOf(false) }
  var searchInProgress by rememberSaveable { mutableStateOf(false) }
  var useRegexForSearch by rememberSaveable { mutableStateOf(false) }
  var searchQuery by rememberSaveable { mutableStateOf("") }
  var searchRegexError by remember { mutableStateOf(false) }

  // Value: tagIndex start and end.
  var searchHitIndexMap by remember { mutableStateOf<Map<SearchHitKey, List<HitIndex>>>(emptyMap()) }
  var searchHits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
  var currentSearchHitIndex by remember { mutableIntStateOf(-1) }
  var showHitCount by remember { mutableStateOf(false) }
  val snackbarHostState = remember { SnackbarHostState() }
  var appliedFilters by remember { mutableStateOf(false) }
  var logcatSessionStatus by remember {
    mutableStateOf<LogcatSessionStatusType>(LogcatSessionStatusType.Starting)
  }
  val lifecycleOwner = LocalLifecycleOwner.current
  var showDisplayOptions by rememberSaveable { mutableStateOf(false) }

  fun closeSearchBar() {
    showSearchBar = false
    searchHitIndexMap = emptyMap()
    searchHits = emptyList()
    currentSearchHitIndex = -1
    focusManager.clearFocus()
    searchQuery = ""
  }

  BackHandler(
    enabled = showSearchBar || viewModel.recordStatus.isIdle(),
  ) {
    // Close the search bar if it was open, otherwise close the app.
    if (showSearchBar) {
      closeSearchBar()
    } else {
      // Logcat service should get stopped automatically as the view model is cleared.
      onNavBack()
    }
  }

  val restartLogCollectionTrigger = remember { Channel<Unit>(capacity = 1) }

  val mainActivityViewModel = viewModel<MainActivityViewModel>(
    viewModelStoreOwner = LocalActivity.current as ComponentActivity,
  )
  val db = remember(context) { LogcatReaderDatabase.getInstance(context) }
  LaunchedEffect(viewModel, db, lifecycleOwner) {
    viewModel.logcatSessionStatus
      .collectLatest { status ->
        when (status) {
          is LogcatSessionStatus.Started -> coroutineScope {
            val logcatSession = status.session
            logcatPaused = logcatSession.isPaused

            // Listen for changes to `logcatPaused` and pause/resume LogcatSession accordingly.
            launch {
              snapshotFlow { logcatPaused }
                .collect {
                  logcatSession.isPaused = it
                }
            }

            if (logcatSession.isRecording) {
              viewModel.recordStatus = RecordStatus.RecordingInProgress
            }

            launch {
              mainActivityViewModel.stopRecordingSignal.collect {
                if (viewModel.recordStatus == RecordStatus.RecordingInProgress) {
                  if (logcatSession.isRecording) {
                    viewModel.recordStatus = RecordStatus.SaveRecordedLogs
                  } else {
                    viewModel.recordStatus = RecordStatus.Idle
                  }
                }
              }
            }

            snapshotFlow { filterOnSearch }
              .collectLatest { filterOnSearch ->
                db.filterDao().filters()
                  .map { filters -> filters.filter { it.enabled } }
                  .collectLatest { filters ->
                    appliedFilters = filters.isNotEmpty()

                    val infoMap = if (LogcatSession.logcatCapabilities().uidSupported) {
                      snapshotFlow { appInfoMap }.filterNotNull().first()
                    } else {
                      null
                    }

                    val excludeFilters = filters.filter { it.exclude }
                      .map { filterInfo ->
                        LogFilter(
                          filterInfo = filterInfo,
                          appInfoMap = infoMap,
                        )
                      }

                    suspend fun collectLogs(searchQuery: String? = null) {
                      val includeFilters = filters.filter { !it.exclude }
                        .map { filterInfo ->
                          LogFilter(
                            filterInfo = filterInfo,
                            appInfoMap = infoMap,
                          )
                        }
                        .toMutableList<Filter>()
                      if (searchQuery != null) {
                        includeFilters += SearchFilter(
                          query = searchQuery,
                          appInfoMap = infoMap,
                        )
                      }
                      withContext(Dispatchers.Default) {
                        logcatSession.setFilters(
                          filters = includeFilters,
                          exclusion = false
                        )
                        logcatSession.setFilters(
                          filters = excludeFilters,
                          exclusion = true
                        )
                      }

                      logcatSessionStatus = LogcatSessionStatusType.Started

                      restartLogCollectionTrigger.receiveAsFlow()
                        .onStart { emit(Unit) }
                        .collectLatest {
                          lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                            logsState.clear()
                            logcatSession.logs
                              .collect { logs ->
                                logsState += logs
                              }
                          }
                        }
                    }

                    if (filterOnSearch) {
                      snapshotFlow { searchQuery }
                        .collectLatest { searchQuery ->
                          delay(100)
                          collectLogs(searchQuery.takeIf { it.isNotEmpty() })
                        }
                    } else {
                      collectLogs()
                    }
                  }
              }
          }
          LogcatSessionStatus.FailedToStart -> {
            logcatSessionStatus = LogcatSessionStatusType.FailedToStart
          }
          null -> {
            // Do nothing.
          }
        }
      }
  }

  Scaffold(
    modifier = modifier,
    contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical),
    topBar = {
      val startedRecordingMessage = stringResource(R.string.started_recording)
      val saveFailedMessage = stringResource(R.string.failed_to_save_logs)

      LaunchedEffect(viewModel) {
        snapshotFlow { viewModel.recordStatus }
          .map { it == RecordStatus.RecordingInProgress }
          .collect { isRecording ->
            viewModel.updateNotification(showStopRecording = isRecording)
          }
      }

      val errorText = stringResource(R.string.error)
      LaunchedEffect(viewModel, context) {
        var lastShownSnackBar: Job? = null
        snapshotFlow { viewModel.recordStatus }
          .collect { status ->
            when (status) {
              RecordStatus.Idle -> Unit
              RecordStatus.RecordingInProgress -> {
                val logcatSession = viewModel.awaitLogcatSession()

                if (!logcatSession.isRecording) {
                  val recordingFileInfo = createFileToStartRecording(context)
                  if (recordingFileInfo == null) {
                    context.showToast(errorText)
                    viewModel.recordStatus = RecordStatus.Idle
                    return@collect
                  }

                  val writer = recordingFileInfo.createBufferedWriter(context)
                  if (writer == null) {
                    context.showToast(errorText)
                    viewModel.recordStatus = RecordStatus.Idle
                    return@collect
                  }

                  logcatSession.startRecording(
                    recordingFileInfo = recordingFileInfo,
                    writer = writer,
                  )

                  lastShownSnackBar?.cancel()
                  lastShownSnackBar = launch {
                    snackbarHostState.showSnackbar(
                      message = startedRecordingMessage,
                      withDismissAction = true,
                      duration = SnackbarDuration.Short,
                    )
                  }
                }
              }
              RecordStatus.SaveRecordedLogs -> {
                val logcatSession = viewModel.awaitLogcatSession()
                val info = withContext(Dispatchers.IO) { logcatSession.stopRecording() }

                if (info != null) {
                  lastShownSnackBar?.cancel()
                  lastShownSnackBar = null
                  viewModel.recordStatus = RecordStatus.Idle
                  viewModel.savedLogsSheetState = SavedLogsBottomSheetState.Show(
                    fileName = info.fileName,
                    uri = info.uri,
                    isCustomLocation = info.isCustomLocation,
                  )
                } else {
                  viewModel.recordStatus = RecordStatus.Idle
                  lastShownSnackBar?.cancel()
                  lastShownSnackBar = launch {
                    snackbarHostState.showSnackbar(
                      message = saveFailedMessage,
                      withDismissAction = true,
                      duration = SnackbarDuration.Short,
                    )
                  }
                }
              }
            }
          }
      }

      var saveLogsInProgress by remember { mutableStateOf(false) }

      val logcatSessionStarted = logcatSessionStatus == LogcatSessionStatusType.Started
      AppBar(
        title = stringResource(R.string.device_logs),
        subtitle = if (logsState.isEmpty()) {
          null
        } else {
          if (logsState.isFull()) {
            "${logsState.size} [${stringResource(R.string.buffer_full)}]"
          } else {
            logsState.size.toString()
          }
        },
        filtered = appliedFilters,
        isPaused = logcatPaused,
        searchEnabled = logcatSessionStarted,
        pauseEnabled = viewModel.recordStatus.isIdle() && logcatSessionStarted,
        recordEnabled = !logcatPaused &&
          viewModel.recordStatus != RecordStatus.SaveRecordedLogs && logcatSessionStarted,
        recordStatus = viewModel.recordStatus,
        showDropDownMenu = showDropDownMenu,
        saveEnabled = logcatSessionStarted && logsState.isNotEmpty(),
        saveLogsInProgress = saveLogsInProgress,
        restartLogcatEnabled = viewModel.recordStatus.isIdle(),
        onClickSearch = {
          showSearchBar = true
        },
        onClickPause = {
          logcatPaused = !logcatPaused
        },
        onClickRecord = {
          when (viewModel.recordStatus) {
            RecordStatus.Idle -> {
              viewModel.recordStatus = RecordStatus.RecordingInProgress
            }
            RecordStatus.RecordingInProgress -> {
              viewModel.recordStatus = RecordStatus.SaveRecordedLogs
            }
            RecordStatus.SaveRecordedLogs -> Unit
          }
        },
        onShowDropdownMenu = {
          showDropDownMenu = true
        },
        onDismissDropdownMenu = {
          showDropDownMenu = false
        },
        onClickClear = {
          coroutineScope.launch {
            val logcatSession = viewModel.awaitLogcatSession()
            withContext(Dispatchers.Default) { logcatSession.clearLogs() }
            restartLogCollectionTrigger.send(Unit)
          }
        },
        onClickFilter = {
          onShowFiltersScreen(null)
        },
        onClickDisplayOptions = {
          showDisplayOptions = true
        },
        onClickSave = {
          saveLogsInProgress = true
          coroutineScope.launch {
            val logs = logsState.buffer().clone() // Create a copy
            if (logs.isNotEmpty()) {
              when (val result = saveLogsToFile(context, logs)) {
                is SaveResult.Failure -> {
                  context.showToast(saveFailedMessage)
                  saveLogsInProgress = false
                }
                is SaveResult.Success -> {
                  saveLogsInProgress = false
                  viewModel.savedLogsSheetState = SavedLogsBottomSheetState.Show(
                    fileName = result.fileName,
                    uri = result.uri,
                    isCustomLocation = result.isCustomLocation,
                  )
                }
              }
            }
          }
        },
        onClickSavedLogs = {
          onShowSavedLogsScreen()
        },
        onClickRestartLogcat = {
          if (viewModel.restartLogcatSession()) {
            logcatSessionStatus = LogcatSessionStatusType.Starting
          }
        },
        onClickSettings = {
          onShowSettingsScreen()
        },
      )
      AnimatedVisibility(
        visible = showSearchBar,
        enter = fadeIn(),
        exit = fadeOut(),
      ) {
        SearchLogsTopBar(
          searchQuery = searchQuery,
          searchInProgress = searchInProgress && !filterOnSearch,
          showHitCount = showHitCount && !filterOnSearch,
          hitCount = searchHits.size,
          currentHitIndex = currentSearchHitIndex,
          onQueryChange = { searchQuery = it },
          onClose = ::closeSearchBar,
          onPrevious = {
            focusManager.clearFocus()
            if (currentSearchHitIndex - 1 >= 0) {
              currentSearchHitIndex -= 1
            } else {
              currentSearchHitIndex = searchHits.size - 1
            }
          },
          onNext = {
            focusManager.clearFocus()
            currentSearchHitIndex = (currentSearchHitIndex + 1) % searchHits.size
          },
          regexEnabled = useRegexForSearch,
          regexError = searchRegexError,
          onClickRegex = {
            useRegexForSearch = !useRegexForSearch
            if (!useRegexForSearch) {
              searchRegexError = false
            }
          },
          showRegexOption = !filterOnSearch,
          showSearchNav = !filterOnSearch,
        )
      }
    },
    floatingActionButton = {
      SnapScrollFab(
        visible = showScrollSnapperFabs,
        scrollToTopInteractionSource = snapToTopInteractionSource,
        scrollToBottomInteractionSource = snapToBottomInteractionSource,
        onClickScrollToTop = {
          coroutineScope.launch {
            lazyListState.scrollToItem(0)
          }
        },
        onClickScrollToBottom = {
          coroutineScope.launch {
            if (logsState.isNotEmpty()) {
              if (!showSearchBar || searchQuery.isEmpty()) {
                snapToBottom = true
              }
              lazyListState.scrollToItem(logsState.size)
            }
          }
        },
      )
    },
    snackbarHost = {
      SnackbarHost(hostState = snackbarHostState)
    }
  ) { innerPadding ->
    if (showSearchBar && !filterOnSearch) {
      LaunchedEffect(Unit) {
        snapshotFlow { Pair(searchQuery, useRegexForSearch) }
          .collectLatest { (searchQuery, useRegex) ->
            delay(100L)

            // Reset search state on every new search
            searchRegexError = false
            searchInProgress = false
            searchHitIndexMap = emptyMap()
            searchHits = emptyList()
            currentSearchHitIndex = -1
            showHitCount = searchQuery.isNotEmpty()
            if (searchQuery.isNotEmpty()) {
              searchInProgress = true
              var scrolled = false
              val searchRegex = if (useRegex) {
                withContext(Dispatchers.Default) {
                  searchQuery.toRegexOrNull()
                }.also { searchRegex ->
                  searchRegexError = searchRegex == null
                }
              } else {
                null
              }

              suspend fun performSearch(logs: List<Log>): SearchResult {
                return when {
                  useRegex && searchRegex == null -> {
                    SearchResult(hitIndexMap = emptyMap(), hits = emptyList())
                  }
                  searchRegex != null -> {
                    searchLogs(
                      logs = logs,
                      appInfoMap = appInfoMap.orEmpty(),
                      searchRegex = searchRegex,
                    )
                  }
                  else -> {
                    searchLogs(
                      logs = logs,
                      appInfoMap = appInfoMap.orEmpty(),
                      searchQuery = searchQuery,
                    )
                  }
                }
              }

              suspend fun onLogsChanged(logs: List<Log>) {
                val (hitIndexMap, hits) = performSearch(logs)

                searchHitIndexMap = hitIndexMap
                searchHits = hits

                if (!scrolled) {
                  searchInProgress = false
                  if (searchHits.isNotEmpty()) {
                    snapToBottom = false
                    // Give it some time to stop auto-scroll before trying to scroll to the
                    // first hit.
                    delay(50)
                    currentSearchHitIndex = 0
                    scrolled = true
                  } else {
                    currentSearchHitIndex = -1
                  }
                }
              }

              // Poll every second to include newer logs in the search.
              var prevLastLogId: Int = -1
              while (isActive) {
                // Perform search only if new logs have been added.
                val lastLogId = logsState.lastOrNull()?.id ?: -1
                if (lastLogId != prevLastLogId) {
                  try {
                    // TODO(darshan): one optimization that we could here is instead of making
                    // a copy of logsState on each poll, we can only consider the newly added
                    // logs since the prevLastLogId, and search them instead.
                    onLogsChanged(logsState.buffer())
                  } catch (_: OutOfMemoryError) {
                    Logger.debug(TAG, "OOM when searching - attempting to GC and try again")
                    searchHitIndexMap = emptyMap()
                    searchHits = emptyList()
                    currentSearchHitIndex = -1
                    Runtime.getRuntime().gc()
                  }
                  prevLastLogId = lastLogId
                }
                delay(1.seconds)
              }
            }
          }
      }
      if (searchQuery.isNotEmpty()) {
        LaunchedEffect(lazyListState) {
          snapshotFlow { searchHits to currentSearchHitIndex }
            .filter { (_, hitIndex) -> hitIndex != -1 }
            .collectLatest { (hits, hitIndex) ->
              if (hitIndex < hits.size) {
                val scrollIndex = hits[hitIndex].index
                if (scrollIndex != -1 && scrollIndex < lazyListState.layoutInfo.totalItemsCount) {
                  lazyListState.scrollToItem(scrollIndex)
                }
              }
            }
        }
      }
    }

    if (viewModel.savedLogsSheetState is SavedLogsBottomSheetState.Show) {
      val saveInfo = viewModel.savedLogsSheetState as SavedLogsBottomSheetState.Show
      SavedLogsBottomSheet(
        fileName = saveInfo.fileName,
        uri = saveInfo.uri,
        isCustomLocation = saveInfo.isCustomLocation,
        onDismiss = {
          viewModel.savedLogsSheetState = SavedLogsBottomSheetState.Hide
        },
        onClickViewLogs = { uri ->
          viewModel.savedLogsSheetState = SavedLogsBottomSheetState.Hide
          onShowSavedLogsViewerScreen(uri)
        }
      )
    }

    MaybeShowPermissionRequiredDialog()

    if (logcatSessionStatus != LogcatSessionStatusType.Started || logsState.isEmpty()) {
      val message = when (logcatSessionStatus) {
        LogcatSessionStatusType.Starting -> {
          stringResource(R.string.starting_logcat_session)
        }
        LogcatSessionStatusType.FailedToStart -> {
          stringResource(R.string.unable_to_start_logcat_error_msg)
        }
        LogcatSessionStatusType.Started -> {
          // The logs must be empty at this point.
          stringResource(R.string.waiting_for_logs)
        }
      }
      val statusType = if (logcatSessionStatus == LogcatSessionStatusType.FailedToStart) {
        StatusType.Error
      } else {
        StatusType.Loading
      }
      Box(
        modifier = Modifier
          .fillMaxSize()
          .consumeWindowInsets(innerPadding)
          .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
      ) {
        StatusMessage(
          message = message,
          type = statusType,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    } else {
      val lifecycle = LocalLifecycleOwner.current.lifecycle

      if (snapToBottom) {
        LaunchedEffect(lazyListState, compactViewPreference) {
          showScrollSnapperFabs = false
          snapshotFlow {
            // The reason for reading the last value is to ensure we get an emission once
            // the size gets capped to the capacity since the recently added value is always
            // different.
            logsState.size to logsState.lastOrNull()
          }
            .collect { (count, _) ->
              if (count > 0) {
                lazyListState.scrollToItem(count)
              }
            }
        }
      } else {
        LaunchedEffect(lazyListState, compactViewPreference) {
          combine(
            snapshotFlow { lazyListState.isScrollInProgress },
            snapToTopInteractionSource.interactions.stateIn(this, Eagerly, null),
            snapToBottomInteractionSource.interactions.stateIn(this, Eagerly, null),
          ) { isScrollInProgress, snapUpInteraction, snapDownInteraction ->
            Triple(isScrollInProgress, snapUpInteraction, snapDownInteraction)
          }
            .onStart {
              Triple(true, null, null)
            }
            .collectLatest { (isScrollInProgress, snapUpInteraction, snapDownInteraction) ->
              val isFabPressed = snapUpInteraction is Press || snapDownInteraction is Press
              if (isScrollInProgress) {
                showScrollSnapperFabs = true
              } else {
                if (!isFabPressed) {
                  delay(SNAP_SCROLL_HIDE_DELAY_MS)
                  showScrollSnapperFabs = false
                }
              }
            }
        }
      }

      val enabledLogItems = remember(toggleableLogItemsPref) {
        toggleableLogItemsPref.orEmpty().map {
          ToggleableLogItem.entries[it.toInt()]
        }.toSet()
      }

      LogsList(
        modifier = Modifier
          .fillMaxSize()
          .consumeWindowInsets(innerPadding)
          .pointerInput(lifecycle, focusManager) {
            lifecycle.currentStateFlow.collectLatest { state ->
              if (state.isAtLeast(Lifecycle.State.RESUMED)) {
                awaitPointerEventScope {
                  while (true) {
                    val event = awaitPointerEvent()
                    when (event.type) {
                      PointerEventType.Press, PointerEventType.Move -> {
                        snapToBottom = false
                        focusManager.clearFocus()
                      }
                    }
                  }
                }
              }
            }
          },
        contentPadding = innerPadding,
        listStyle = if (!showSearchBar && compactViewPreference) {
          LogsListStyle.Compact
        } else {
          LogsListStyle.Default
        },
        enabledLogItems = enabledLogItems,
        logs = logsState,
        appInfoMap = appInfoMap.orEmpty(),
        searchHitIndexMap = searchHitIndexMap,
        searchHits = searchHits,
        onClick = if (!compactViewPreference) {
          { index ->
            viewModel.showCopyToClipboardSheet = logsState[index]
            snapToBottom = false
          }
        } else null,
        onLongClick = { index ->
          viewModel.showLongClickOptionsSheet = logsState[index]
          snapToBottom = false
        },
        state = lazyListState,
        currentSearchHitIndex = currentSearchHitIndex,
      )

      viewModel.showCopyToClipboardSheet?.let { log ->
        CopyLogClipboardBottomSheet(
          log = log,
          onDismiss = { viewModel.showCopyToClipboardSheet = null },
        )
      }
    }

    viewModel.showLongClickOptionsSheet?.let { log ->
      val packageName = log.uid?.let { uid ->
        if (uid.isNum) {
          appInfoMap.orEmpty()[uid.value]?.packageName
        } else {
          uid.value
        }
      }
      LongClickOptionsSheet(
        showCopyToClipboard = compactViewPreference,
        onDismiss = { viewModel.showLongClickOptionsSheet = null },
        onClickFilter = {
          val prepopulateFilterInfo = PrepopulateFilterInfo(
            log = log,
            packageName = packageName,
            exclude = false,
          )
          onShowFiltersScreen(prepopulateFilterInfo)
          viewModel.showLongClickOptionsSheet = null
        },
        onClickExclude = {
          val prepopulateFilterInfo = PrepopulateFilterInfo(
            log = log,
            packageName = packageName,
            exclude = true,
          )
          onShowFiltersScreen(prepopulateFilterInfo)
          viewModel.showLongClickOptionsSheet = null
        },
        onClickCopyToClipboard = {
          viewModel.showCopyToClipboardSheet = log
          viewModel.showLongClickOptionsSheet = null
        }
      )
    }

    if (showDisplayOptions) {
      DisplayOptionsSheet(
        initialEnabledLogcatItems = toggleableLogItemsPref.orEmpty().map {
          ToggleableLogItem.entries[it.toInt()]
        }.toSet(),
        initialCompactView = compactViewPreference,
        onSave = { enabledLogItems, compactView ->
          showDisplayOptions = false
          compactViewPreference = compactView
          toggleableLogItemsPref = enabledLogItems.map {
            it.ordinal.toString()
          }.toSet()
        },
        onDismiss = {
          showDisplayOptions = false
        }
      )
    }
  }
}

private sealed interface LogcatSessionStatusType {
  data object Starting : LogcatSessionStatusType
  data object Started : LogcatSessionStatusType
  data object FailedToStart : LogcatSessionStatusType
}

private sealed interface StatusType {
  data object Loading : StatusType
  data object Error : StatusType
}

@Composable
private fun StatusMessage(
  message: String,
  type: StatusType,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    AnimatedContent(
      type,
      modifier = Modifier.size(48.dp),
      transitionSpec = { fadeIn() togetherWith fadeOut() }
    ) { target ->
      when (target) {
        StatusType.Error -> {
          Icon(
            modifier = Modifier.fillMaxSize(),
            imageVector = Icons.Default.Error,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
          )
        }
        StatusType.Loading -> {
          CircularProgressIndicator(
            modifier = Modifier.fillMaxSize(),
            strokeWidth = 4.dp,
          )
        }
      }
    }

    Spacer(Modifier.height(8.dp))
    AnimatedContent(
      message,
      transitionSpec = { fadeIn() togetherWith fadeOut() }
    ) { targetMessage ->
      Text(
        text = targetMessage,
        textAlign = TextAlign.Center,
        style = AppTypography.bodyLarge,
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DisplayOptionsSheet(
  initialEnabledLogcatItems: Set<ToggleableLogItem>,
  initialCompactView: Boolean,
  onSave: (enabledLogItems: Set<ToggleableLogItem>, compactView: Boolean) -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  ModalBottomSheet(
    modifier = modifier.statusBarsPadding(),
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
  ) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
      var compactView by remember { mutableStateOf(initialCompactView) }
      val enabledLogcatItems = remember {
        mutableStateMapOf(
          *ToggleableLogItem.entries.map { entry ->
            Pair(entry, entry in initialEnabledLogcatItems)
          }.toTypedArray()
        )
      }
      Row(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          modifier = Modifier.weight(1f),
          text = stringResource(R.string.display_options),
          style = AppTypography.headlineMedium,
        )
        Button(
          onClick = {
            onSave(
              enabledLogcatItems.filterValues { it }.keys,
              compactView,
            )
          },
        ) {
          Text(
            stringResource(R.string.save),
            style = AppTypography.titleMedium,
          )
        }
      }
      Spacer(modifier = Modifier.height(16.dp))
      val logcatCapabilities by LogcatSession.capabilities.collectAsState()
      FlowRow(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
      ) {
        ToggleableLogItem.entries
          .filter { item ->
            if (logcatCapabilities.uidSupported) {
              true
            } else {
              item != ToggleableLogItem.PackageName
            }
          }
          .fastForEach { entry ->
            FilterChip(
              selected = enabledLogcatItems.getValue(entry),
              onClick = {
                enabledLogcatItems[entry] = !enabledLogcatItems.getValue(entry)
              },
              enabled = !compactView || entry == ToggleableLogItem.Tag,
              label = {
                Text(stringResource(entry.labelRes))
              }
            )
          }
      }
      ListItem(
        modifier = Modifier
          .fillMaxWidth()
          .clickable {
            compactView = !compactView
          },
        leadingContent = {
          Icon(Icons.Default.ViewCompact, contentDescription = null)
        },
        headlineContent = {
          Text(stringResource(R.string.compact_view))
        },
        trailingContent = {
          Switch(
            checked = compactView,
            onCheckedChange = null,
          )
        },
        colors = ListItemDefaults.colors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
      )
      Spacer(modifier = Modifier.height(16.dp))
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LongClickOptionsSheet(
  showCopyToClipboard: Boolean,
  onDismiss: () -> Unit,
  onClickFilter: () -> Unit,
  onClickExclude: () -> Unit,
  onClickCopyToClipboard: () -> Unit,
  modifier: Modifier = Modifier,
) {
  ModalBottomSheet(
    modifier = modifier.statusBarsPadding(),
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
  ) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
      if (showCopyToClipboard) {
        ListItem(
          modifier = Modifier
            .fillMaxWidth()
            .clickable {
              onClickCopyToClipboard()
            },
          headlineContent = {
            Text(stringResource(R.string.copy_to_clipboard))
          },
          colors = ListItemDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
          ),
        )
      }
      ListItem(
        modifier = Modifier
          .fillMaxWidth()
          .clickable {
            onClickFilter()
          },
        headlineContent = {
          Text(stringResource(R.string.filter))
        },
        colors = ListItemDefaults.colors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
      )
      ListItem(
        modifier = Modifier
          .fillMaxWidth()
          .clickable {
            onClickExclude()
          },
        headlineContent = {
          Text(stringResource(R.string.exclude))
        },
        colors = ListItemDefaults.colors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SavedLogsBottomSheet(
  fileName: String,
  uri: Uri,
  isCustomLocation: Boolean,
  onDismiss: () -> Unit,
  onClickViewLogs: (Uri) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  ModalBottomSheet(
    modifier = modifier.statusBarsPadding(),
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
  ) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
      ListItem(
        modifier = Modifier.fillMaxWidth(),
        headlineContent = {
          Text(
            modifier = Modifier.weight(1f),
            text = stringResource(R.string.saved_as_filename).format(fileName),
            style = AppTypography.titleMedium,
          )
        },
        colors = ListItemDefaults.colors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
      )
      ListItem(
        modifier = Modifier
          .fillMaxWidth()
          .clickable {
            onClickViewLogs(uri)
          },
        leadingContent = {
          Icon(imageVector = Icons.AutoMirrored.Default.ViewList, contentDescription = null)
        },
        headlineContent = {
          Text(text = stringResource(R.string.view_log))
        },
        colors = ListItemDefaults.colors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
      )
      ListItem(
        modifier = Modifier
          .fillMaxWidth()
          .clickable {
            onDismiss()
            ShareUtils.shareSavedLogs(
              context = context,
              uri = uri,
              isCustom = isCustomLocation,
            )
          },
        leadingContent = {
          Icon(imageVector = Icons.Default.Share, contentDescription = null)
        },
        headlineContent = {
          Text(text = stringResource(R.string.share))
        },
        colors = ListItemDefaults.colors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
      )
    }
  }
}

/**
 * Bundles everything the [AppBar] needs to render a single customizable toolbar action in either
 * location (pinned icon button or overflow menu row). It pairs the action identity with its
 * resolved presentation and behavior.
 *
 * - [label] is a pre-resolved [String] (not a `@StringRes`) because some actions flip their label
 *   based on state (e.g. PauseResume flips between pause/resume on `isPaused`).
 * - [icon] is a `@Composable` slot (not an `ImageVector`) because some actions have state-dependent
 *   icons (PauseResume, Record) or render a progress indicator instead of an icon (Save, Record).
 * - [enabled] carries the existing per-action enablement rules unchanged.
 */
private data class ToolbarActionSpec(
  val action: LogcatToolbarAction,
  val label: String,
  val enabled: Boolean,
  val icon: @Composable () -> Unit,
  val onClick: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppBar(
  title: String,
  subtitle: String?,
  searchEnabled: Boolean,
  filtered: Boolean,
  isPaused: Boolean,
  pauseEnabled: Boolean,
  recordEnabled: Boolean,
  recordStatus: RecordStatus,
  showDropDownMenu: Boolean,
  saveEnabled: Boolean,
  saveLogsInProgress: Boolean,
  restartLogcatEnabled: Boolean,
  onClickSearch: () -> Unit,
  onClickPause: () -> Unit,
  onClickRecord: () -> Unit,
  onShowDropdownMenu: () -> Unit,
  onDismissDropdownMenu: () -> Unit,
  onClickDisplayOptions: () -> Unit,
  onClickFilter: () -> Unit,
  onClickSave: () -> Unit,
  onClickSavedLogs: () -> Unit,
  onClickClear: () -> Unit,
  onClickRestartLogcat: () -> Unit,
  onClickSettings: () -> Unit,
) {
  TopAppBar(
    title = {
      Column(
        modifier = Modifier
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
          .animateContentSize(
            animationSpec = spring(
              stiffness = Spring.StiffnessMedium,
              visibilityThreshold = IntSize.VisibilityThreshold,
            )
          )
      ) {
        Text(
          text = title,
          overflow = TextOverflow.Ellipsis,
          maxLines = 1,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (filtered) {
            Icon(
              modifier = Modifier.size(16.dp),
              imageVector = Icons.Default.FilterList,
              contentDescription = null,
            )
            Spacer(modifier = Modifier.width(4.dp))
          }
          subtitle?.let {
            Text(
              text = it,
              style = AppTypography.titleSmall,
              overflow = TextOverflow.Ellipsis,
              maxLines = 1,
            )
          }
        }
      }
    },
    colors = TopAppBarDefaults.topAppBarColors(
      containerColor = MaterialTheme.colorScheme.primaryContainer,
      titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ),
    actions = {
      // Build a spec (data + resolved presentation + behavior) for every customizable action,
      // then render the pinned specs as icon buttons and the rest as overflow menu rows.
      val specsByAction: Map<LogcatToolbarAction, ToolbarActionSpec> = mapOf(
        LogcatToolbarAction.Search to ToolbarActionSpec(
          action = LogcatToolbarAction.Search,
          label = stringResource(R.string.search),
          enabled = searchEnabled,
          icon = { Icon(Icons.Default.Search, contentDescription = null) },
          onClick = onClickSearch,
        ),
        LogcatToolbarAction.PauseResume to ToolbarActionSpec(
          action = LogcatToolbarAction.PauseResume,
          label = if (isPaused) {
            stringResource(R.string.resume)
          } else {
            stringResource(R.string.pause)
          },
          enabled = pauseEnabled,
          icon = {
            if (isPaused) {
              Icon(Icons.Default.PlayArrow, contentDescription = null)
            } else {
              Icon(Icons.Default.Pause, contentDescription = null)
            }
          },
          onClick = onClickPause,
        ),
        LogcatToolbarAction.Record to ToolbarActionSpec(
          action = LogcatToolbarAction.Record,
          label = when (recordStatus) {
            RecordStatus.Idle -> stringResource(R.string.start_recording)
            RecordStatus.RecordingInProgress -> stringResource(R.string.stop_recording)
            RecordStatus.SaveRecordedLogs -> stringResource(R.string.saving_recorded_logs)
          },
          enabled = recordEnabled,
          icon = {
            when (recordStatus) {
              RecordStatus.Idle -> {
                Icon(Icons.Default.FiberManualRecord, contentDescription = null)
              }
              RecordStatus.RecordingInProgress -> {
                Icon(Icons.Default.Stop, contentDescription = null)
              }
              RecordStatus.SaveRecordedLogs -> {
                CircularProgressIndicator(
                  modifier = Modifier.size(20.dp),
                  strokeWidth = 2.dp,
                )
              }
            }
          },
          onClick = onClickRecord,
        ),
        LogcatToolbarAction.Clear to ToolbarActionSpec(
          action = LogcatToolbarAction.Clear,
          label = stringResource(R.string.clear),
          enabled = true,
          icon = { Icon(Icons.Default.Clear, contentDescription = null) },
          onClick = onClickClear,
        ),
        LogcatToolbarAction.Filters to ToolbarActionSpec(
          action = LogcatToolbarAction.Filters,
          label = stringResource(R.string.filters),
          enabled = true,
          icon = { Icon(Icons.Default.FilterList, contentDescription = null) },
          onClick = onClickFilter,
        ),
        LogcatToolbarAction.Save to ToolbarActionSpec(
          action = LogcatToolbarAction.Save,
          label = stringResource(R.string.save),
          enabled = saveEnabled,
          icon = {
            if (saveLogsInProgress) {
              CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp,
              )
            } else {
              Icon(Icons.Default.Save, contentDescription = null)
            }
          },
          onClick = onClickSave,
        ),
        LogcatToolbarAction.SavedLogs to ToolbarActionSpec(
          action = LogcatToolbarAction.SavedLogs,
          label = stringResource(R.string.saved_logs),
          enabled = true,
          icon = { Icon(Icons.Default.Folder, contentDescription = null) },
          onClick = onClickSavedLogs,
        ),
        LogcatToolbarAction.DisplayOptions to ToolbarActionSpec(
          action = LogcatToolbarAction.DisplayOptions,
          label = stringResource(R.string.display_options),
          enabled = true,
          icon = { Icon(Icons.Default.DisplaySettings, contentDescription = null) },
          onClick = onClickDisplayOptions,
        ),
        LogcatToolbarAction.RestartLogcat to ToolbarActionSpec(
          action = LogcatToolbarAction.RestartLogcat,
          label = stringResource(R.string.restart_logcat),
          enabled = restartLogcatEnabled,
          icon = { Icon(Icons.Default.RestartAlt, contentDescription = null) },
          onClick = onClickRestartLogcat,
        ),
      )
      // Read the persisted pinned set. The tolerant parser handles a null/malformed value by
      // falling back to the default. Pinned specs render as icon buttons in this order; every
      // customizable action not in the pinned set renders as an overflow row in enum declaration
      // order.
      val toolbarPref by rememberStringSharedPreference(
        key = SettingsPrefKeys.Appearance.KEY_TOOLBAR_ACTIONS,
        default = SettingsPrefKeys.Appearance.Default.TOOLBAR_ACTIONS,
      )
      val pinned = remember(toolbarPref) { parseToolbarActions(toolbarPref) }
      val pinnedSet = pinned.toSet()
      Row(
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
      ) {
        pinned.forEach { action ->
          val spec = specsByAction.getValue(action)
          WithTooltip(
            text = spec.label,
          ) {
            IconButton(
              onClick = spec.onClick,
              enabled = spec.enabled,
              colors = IconButtonDefaults.iconButtonColors(
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
              ),
            ) {
              spec.icon()
            }
          }
        }
        Box {
          WithTooltip(
            text = stringResource(R.string.more_options),
          ) {
            IconButton(
              onClick = onShowDropdownMenu,
              colors = IconButtonDefaults.iconButtonColors(
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
              ),
            ) {
              Icon(Icons.Default.MoreVert, contentDescription = null)
            }
          }
          DropdownMenu(
            expanded = showDropDownMenu,
            onDismissRequest = onDismissDropdownMenu,
          ) {
            LogcatToolbarAction.entries.forEach { action ->
              if (action in pinnedSet) return@forEach
              val spec = specsByAction.getValue(action)
              DropdownMenuItem(
                leadingIcon = { spec.icon() },
                text = {
                  Text(
                    text = spec.label,
                  )
                },
                onClick = { onDismissDropdownMenu(); spec.onClick() },
                enabled = spec.enabled,
              )
            }
            // Settings always renders in the overflow menu (it is not a customizable action).
            DropdownMenuItem(
              leadingIcon = {
                Icon(Icons.Default.Settings, contentDescription = null)
              },
              text = {
                Text(
                  text = stringResource(R.string.settings),
                )
              },
              onClick = { onDismissDropdownMenu(); onClickSettings() },
            )
          }
        }
      }
    }
  )
}

sealed interface SaveResult {
  data class Success(
    val fileName: String,
    val uri: Uri,
    val isCustomLocation: Boolean,
  ) : SaveResult

  data object Failure : SaveResult
}

private suspend fun createFileToStartRecording(context: Context): RecordingFileInfo? {
  val createFileResult = withContext(Dispatchers.IO) {
    createFile(context = context, recording = true)
  }

  if (createFileResult == null) return null

  val (uri, isCustomLocation, timestamp) = createFileResult
  val fileName = if (isCustomLocation) {
    DocumentFile.fromSingleUri(context, uri)?.name
  } else {
    uri.toFile().name
  }

  if (fileName == null) return null

  val db = LogcatReaderDatabase.getInstance(context)
  withContext(Dispatchers.IO) {
    db.savedLogsDao().insert(
      SavedLogInfo(
        fileName = fileName,
        path = uri.toString(),
        isCustom = isCustomLocation,
        timestamp = timestamp,
      )
    )
  }

  return RecordingFileInfo(
    fileName = fileName,
    uri = uri,
    isCustomLocation = isCustomLocation
  )
}

private suspend fun RecordingFileInfo.createBufferedWriter(
  context: Context
): BufferedWriter? = withContext(Dispatchers.IO) {
  try {
    if (isCustomLocation) {
      context.contentResolver.openOutputStream(uri)?.bufferedWriter()
    } else {
      uri.toFile().bufferedWriter()
    }
  } catch (_: IOException) {
    null
  }
}

private suspend fun saveLogsToFile(context: Context, logs: List<Log>): SaveResult {
  check(logs.isNotEmpty()) { "logs list is empty" }

  val createFileResult = withContext(Dispatchers.IO) { createFile(context) }
  if (createFileResult == null) {
    return SaveResult.Failure
  }

  val (uri, isCustomLocation, timestamp) = createFileResult
  val success = withContext(Dispatchers.IO) {
    if (isCustomLocation) {
      LogcatUtil.writeToFile(context, logs, uri)
    } else {
      LogcatUtil.writeToFile(logs, uri.toFile())
    }
  }

  if (!success) {
    return SaveResult.Failure
  }

  val fileName = if (isCustomLocation) {
    withContext(Dispatchers.IO) { DocumentFile.fromSingleUri(context, uri)?.name }
  } else {
    uri.toFile().name
  }

  if (fileName == null) {
    return SaveResult.Failure
  }

  val db = LogcatReaderDatabase.getInstance(context)
  withContext(Dispatchers.IO) {
    db.savedLogsDao().insert(
      SavedLogInfo(
        fileName = fileName,
        path = uri.toString(),
        isCustom = isCustomLocation,
        timestamp = timestamp
      )
    )
  }

  return SaveResult.Success(
    fileName = fileName,
    uri = uri,
    isCustomLocation = isCustomLocation,
  )
}

private data class CreateFileResult(
  val uri: Uri,
  val isCustom: Boolean,
  val timestamp: Long,
)

@WorkerThread
private fun createFile(context: Context, recording: Boolean = false): CreateFileResult? {
  val date = Date()
  val timeStamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.getDefault())
    .format(date)
  val fileName = buildString {
    append("logcat_")
    if (recording) {
      append("recording_")
    }
    append(timeStamp)
  }

  val customSaveLocation = context.getDefaultSharedPreferences().getString(
    SettingsPrefKeys.Logcat.KEY_SAVE_LOCATION,
    SettingsPrefKeys.Logcat.Default.SAVE_LOCATION
  )!!

  return if (customSaveLocation.isEmpty()) {
    val file = File(context.filesDir, LOGCAT_DIR)
    file.mkdirs()
    CreateFileResult(
      uri = File(file, "$fileName.txt").toUri(),
      isCustom = false,
      timestamp = date.time,
    )
  } else {
    val documentFile = DocumentFile.fromTreeUri(context, customSaveLocation.toUri())
    val uri = documentFile?.createFile("text/plain", fileName)?.uri
    if (uri == null) {
      return null
    }
    CreateFileResult(
      uri = uri,
      isCustom = true,
      timestamp = date.time,
    )
  }
}

enum class RecordStatus {
  Idle,
  RecordingInProgress,
  SaveRecordedLogs,
  ;

  fun isIdle() = this == Idle
}

sealed interface SavedLogsBottomSheetState {
  data object Hide : SavedLogsBottomSheetState
  data class Show(
    val fileName: String,
    val uri: Uri,
    val isCustomLocation: Boolean,
  ) : SavedLogsBottomSheetState
}

private class SearchFilter(
  private val query: String,
  private val appInfoMap: Map<String, AppInfo>?,
) : Filter {

  private fun matches(s: String, q: String): Boolean {
    return s.contains(other = q, ignoreCase = true)
  }

  private fun matchesPackageName(log: Log): Boolean {
    if (appInfoMap == null) {
      return true
    }

    val uid = log.uid
    if (uid == null) {
      return false
    }
    if (!uid.isNum) {
      return uid.value.contains(query, ignoreCase = true)
    }

    return appInfoMap[uid.value]?.packageName.orEmpty().contains(query, ignoreCase = true)
  }

  override fun apply(log: Log): Boolean {
    if (matches(log.tag, query)) return true
    if (matches(log.msg, query)) return true
    if (matches(log.date, query)) return true
    if (matches(log.time, query)) return true
    if (matches(log.pid, query)) return true
    if (matches(log.tid, query)) return true
    if (matchesPackageName(log)) return true
    return false
  }
}

private class LogFilter(
  private val filterInfo: FilterInfo,
  private val appInfoMap: Map<String, AppInfo>?,
) : Filter {
  private val currentYear = Calendar.getInstance().get(Calendar.YEAR)
  private val regexEnabledTypes = filterInfo.regexEnabledFilterTypes.orEmpty()
  private val messageRegex = filterInfo.message?.let { text ->
    if (RegexEnabledFilterType.Message in regexEnabledTypes) {
      text.toRegex()
    } else {
      null
    }
  }
  private val tagRegex = filterInfo.tag?.let { text ->
    if (RegexEnabledFilterType.Tag in regexEnabledTypes) {
      text.toRegex()
    } else {
      null
    }
  }
  private val packageNameRegex = filterInfo.packageName?.let { text ->
    if (RegexEnabledFilterType.PackageName in regexEnabledTypes) {
      text.toRegex()
    } else {
      null
    }
  }
  private val priorities: Set<String> = if (!filterInfo.logLevels.isNullOrEmpty()) {
    filterInfo.logLevels.map { it.label.first().toString() }.toSet()
  } else {
    emptySet()
  }

  private fun inDateRange(log: Log): Boolean {

    val dateRange = filterInfo.dateRange ?: return true

    val date = log.parseDate() ?: run {
      // Error parsing date time, let it through anyway?
      return true
    }

    return when {
      dateRange.start != null && dateRange.end != null -> {
        date.time >= dateRange.start.time && date.time <= dateRange.end.time
      }
      dateRange.start != null -> date.time >= dateRange.start.time
      dateRange.end != null -> date.time <= dateRange.end.time
      else -> true
    }
  }

  private fun Log.parseDate(): Date? {
    val dateTime = if (date.count { it == '-' } == 2) {
      // `date` is in `yyyy-MM-dd` format.
      "$date $time"
    } else {
      // `date` is in `MM-dd` format.
      "$currentYear-$date $time"
    }
    return try {
      // Try parsing seconds & ms first.
      dateTimeFormat.parse(dateTime)
    } catch (_: ParseException) {
      try {
        // Try parsing minutes only in case parsing seconds/ms failed.
        dateTimeFormatByMinutes.parse(dateTime)
      } catch (_: ParseException) {
        null
      }
    }
  }

  private fun matches(regex: Regex?, target: String): Boolean {
    return if (regex == null) {
      true
    } else {
      regex.matches(target)
    }
  }

  private fun matches(keyword: String?, target: String): Boolean {
    return if (keyword.isNullOrEmpty()) {
      true
    } else {
      target.contains(keyword, ignoreCase = true)
    }
  }

  private fun matchesPriority(log: Log): Boolean {
    return if (priorities.isEmpty()) {
      true
    } else {
      log.priority.value in priorities
    }
  }

  private fun matchesPackageName(log: Log): Boolean {
    if (appInfoMap == null) {
      return true
    }

    val packageName = filterInfo.packageName ?: return true

    val uid = log.uid ?: return false

    if (!uid.isNum) {
      if (packageNameRegex != null) {
        return packageNameRegex.matches(uid.value)
      } else {
        return uid.value.contains(packageName, ignoreCase = true)
      }
    }

    return appInfoMap[uid.value]?.packageName.orEmpty().let { it ->
      if (packageNameRegex != null) {
        packageNameRegex.matches(it)
      } else {
        it.contains(packageName, ignoreCase = true)
      }
    }
  }

  override fun apply(log: Log): Boolean {
    if (tagRegex != null) {
      if (!matches(regex = tagRegex, target = log.tag)) {
        return false
      }
    } else {
      if (!matches(keyword = filterInfo.tag, target = log.tag)) {
        return false
      }
    }

    if (messageRegex != null) {
      if (!matches(regex = messageRegex, target = log.msg)) {
        return false
      }
    } else {
      if (!matches(keyword = filterInfo.message, target = log.msg)) {
        return false
      }
    }

    if (!matchesPackageName(log)) {
      return false
    }

    if (!inDateRange(log)) {
      return false
    }

    if (!matches(keyword = filterInfo.pid?.toString(), target = log.pid)) {
      return false
    }

    if (!matches(keyword = filterInfo.tid?.toString(), target = log.tid)) {
      return false
    }

    if (!matchesPriority(log)) {
      return false
    }

    return true
  }

  companion object {
    private val dateTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS")
    private val dateTimeFormatByMinutes = SimpleDateFormat("yyyy-MM-dd HH:mm")
  }
}

class DeviceLogsViewModel : ViewModel() {

  private val logcatService = MutableStateFlow<LogcatService?>(null)
  private val _logcatSessionStatus = MutableStateFlow<LogcatSessionStatus?>(null)
  val logcatSessionStatus = _logcatSessionStatus.asStateFlow()

  var recordStatus by mutableStateOf(RecordStatus.Idle)
  var savedLogsSheetState by mutableStateOf<SavedLogsBottomSheetState>(
    SavedLogsBottomSheetState.Hide
  )
  var showCopyToClipboardSheet by mutableStateOf<Log?>(null)
  var showLongClickOptionsSheet by mutableStateOf<Log?>(null)

  var serviceCleanup: ServiceCleanup? = null

  private val serviceConnection = object : ServiceConnection {
    override fun onServiceConnected(
      name: ComponentName?,
      service: IBinder,
    ) {
      Logger.debug(TAG, "LogcatService - onServiceConnected")
      logcatService.value = service.getService()
    }

    override fun onServiceDisconnected(name: ComponentName) {
      Logger.debug(TAG, "LogcatService - onServiceDisconnected")
      logcatService.value = null
    }
  }

  init {
    serviceBinderVmRefHashcode = System.identityHashCode(this)
    viewModelScope.launch {
      watchLogcatService()
    }
  }

  fun startService(context: Context) {
    Logger.debug(TAG, "LogcatService - start service")
    val appContext = context.applicationContext
    LogcatService.start(appContext)
    bindLogcatService(appContext)
    serviceCleanup = ServiceCleanup(
      unbinder = {
        Logger.debug(TAG, "LogcatService - unbind service")
        appContext.unbindService(serviceConnection)
      },
      stopper = {
        Logger.debug(TAG, "LogcatService - stop service")
        LogcatService.stop(appContext)
      }
    )
  }

  private fun bindLogcatService(context: Context) {
    Logger.debug(TAG, "LogcatService - bind service")
    context.bindService(
      Intent(context, LogcatService::class.java),
      serviceConnection,
      Context.BIND_ABOVE_CLIENT,
    )
  }

  private suspend fun watchLogcatService() {
    logcatService
      .collectLatest { service ->
        if (service != null) {
          service.logcatSessionStatus
            .collectLatest { status ->
              _logcatSessionStatus.value = status
            }
        } else {
          _logcatSessionStatus.value = null
        }
      }
  }

  fun updateNotification(showStopRecording: Boolean) {
    logcatService.value?.updateNotification(showStopRecording)
  }

  suspend fun awaitLogcatSession(): LogcatSession {
    return _logcatSessionStatus.filterNotNull()
      .filterIsInstance<LogcatSessionStatus.Started>()
      .map { it.session }
      .first()
  }

  fun restartLogcatSession(): Boolean {
    return logcatService.value?.let { service ->
      service.restartLogcatSession()
      true
    } ?: false
  }

  override fun onCleared() {
    serviceCleanup?.unbinder?.invoke()
    // Do not stop the service if recording is active!
    if (recordStatus.isIdle()) {
      // In cases where the app is closed and opened really quickly, `onCleared` gets called on the
      // outgoing instance of this VM _after_ new VM has been instantiated, which leads to
      // LogcatService ultimately getting stopped. To work around this, we check to see if the
      // clearing VM is the same as the one that bound to the service, and stop the service
      // accordingly.
      if (serviceBinderVmRefHashcode == System.identityHashCode(this)) {
        serviceCleanup?.stopper?.invoke()
      }
    }
    serviceCleanup = null
  }

  data class ServiceCleanup(
    val unbinder: () -> Unit,
    val stopper: () -> Unit,
  )

  companion object {
    private var serviceBinderVmRefHashcode = -1
  }
}
