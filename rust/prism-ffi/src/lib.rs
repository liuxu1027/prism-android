// UniFFI bridge between the Android Kotlin UI and the real `prism-core` crate.
// Rewritten against the actual prism-core API (FortoGraphy/prism-download-manager,
// v1.3.0, commit 6426801a):
//   * entry point is `prism_core::manager::Core`, started with
//     `Core::start(CoreOptions { data_dir, ipc, clipboard })` (async);
//   * there is no `PrismCore` / `CoreConfig` / `enable_tray` / `enable_power_actions`.
//   * the UI state comes from one `bootstrap()` call at startup, then from the
//     `CoreEvent` broadcast stream (`subscribe()`); there is no snapshot-polling
//     API on the core side, so this crate keeps its own cache and rebuilds the
//     `FfiSnapshot` from it.
//   * adding a download goes through `add_items(vec![NewItem], StartMode)`;
//     the server probe is the `capture()` flow (background probe, progress via
//     `CaptureUpdated` events); `jobs::probe` is `pub(crate)` and not callable.
//   * torrents go through `add_torrent(TorrentSource, ...)`.
//
// The UDL surface (`prism_ffi.udl`) is intentionally kept compatible with the
// existing Kotlin side (`uniffi.prism_ffi.*`): same type names, same method
// names, plus one addition — `set_default_download_dir` — so the app can switch
// between the public Downloads folder and its private fallback at runtime.

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use prism_core::events::CoreEvent;
use prism_core::manager::{Core, CoreOptions, ItemPatch, NewItem, StartMode};
use prism_core::model::{DownloadItem, Progress, Queue, SegmentInfo};
use prism_core::settings::Settings;
use prism_torrent::TorrentSource;
use tokio::runtime::Runtime;
use tokio::sync::broadcast;

uniffi::include_scaffolding!("prism_ffi");

#[derive(Debug, thiserror::Error)]
pub enum PrismFfiError {
    #[error("Invalid input: {detail}")]
    InvalidInput { detail: String },
    #[error("Engine failure: {detail}")]
    EngineFailure { detail: String },
    #[error("Storage error: {detail}")]
    StorageError { detail: String },
}

impl From<anyhow::Error> for PrismFfiError {
    fn from(e: anyhow::Error) -> Self {
        PrismFfiError::EngineFailure {
            detail: format!("{e:#}"),
        }
    }
}

#[derive(Clone, Debug)]
pub struct FfiSegment {
    pub index: u32,
    pub start_byte: u64,
    pub end_byte: u64,
    pub current_byte: u64,
    pub status: String,
    pub speed_bps: u64,
}

#[derive(Clone, Debug)]
pub struct FfiTask {
    pub id: String,
    pub url: String,
    pub filename: String,
    pub save_path: String,
    pub total_bytes: u64,
    pub downloaded_bytes: u64,
    pub status: String,
    pub category: String,
    pub queue_id: String,
    pub threads: u32,
    pub supports_ranges: bool,
    pub speed_bps: u64,
    pub eta_seconds: Option<i64>,
    pub error_message: Option<String>,
    /// Live job detail from the core (`Progress.detail`): e.g. "Retrying in
    /// 4 s" or "Server allows 4 connections". Shown on the task row next to
    /// the status text, so a stuck-looking download explains itself.
    pub detail: Option<String>,
    pub segments: Vec<FfiSegment>,
}

#[derive(Clone, Debug)]
pub struct FfiQueue {
    pub id: String,
    pub name: String,
    pub max_concurrent: u32,
    pub speed_limit_kbps: u64,
    pub schedule_enabled: bool,
    pub schedule_start: String,
    pub schedule_stop: String,
}

#[derive(Clone, Debug)]
pub struct FfiProbeResult {
    pub final_url: String,
    pub filename: String,
    pub total_bytes: u64,
    pub supports_ranges: bool,
    pub mime_type: String,
    pub category: String,
}

#[derive(Clone, Debug)]
pub struct FfiSnapshot {
    pub tasks: Vec<FfiTask>,
    pub queues: Vec<FfiQueue>,
    pub global_speed_limit_kbps: u64,
    pub default_threads: u32,
}

pub trait PrismProgressListener: Send + Sync {
    fn on_snapshot_updated(&self, snapshot: FfiSnapshot);
    fn on_task_completed(&self, task_id: String, filename: String, save_path: String);
    fn on_task_failed(&self, task_id: String, reason: String);
}

/// How long `probe_url` waits for the background probe to finish.
const PROBE_TIMEOUT: Duration = Duration::from_secs(20);
const PROBE_POLL_INTERVAL: Duration = Duration::from_millis(250);

/// Mutable state shared between the UniFFI methods and the event-forwarding task.
struct Shared {
    core: Core,
    /// Where new downloads go; changeable at runtime (public vs. private dir).
    download_dir: Mutex<PathBuf>,
    cache: Mutex<Cache>,
    listener: Mutex<Option<Arc<dyn PrismProgressListener>>>,
}

/// Mirror of what the UI shows, fed by `bootstrap()` once and by `CoreEvent`s after.
struct Cache {
    /// Keyed by item id; rebuilt into snapshot order by `added_at`.
    items: HashMap<String, DownloadItem>,
    /// Latest live `Progress` per running item (from the ~4 Hz `Progress` events).
    progress: HashMap<String, Progress>,
    queues: Vec<Queue>,
    settings: Settings,
}

/// Forwards `tracing` events into the `log` stream (which `android_logger`
/// writes to logcat). `tracing_subscriber::fmt` formats each event into one
/// line; this writer hands each line to the matching `log::` macro so the
/// level survives. The level comes from `make_writer_for`, which `fmt`
/// calls per event with that event's metadata.
///
/// This is the correct direction for visibility: upstream prism-core logs
/// through `tracing`, and without a subscriber those events are dropped.
/// (`tracing-log`'s `LogTracer` does the opposite — `log` into `tracing` —
/// and was the reason the 2026-12-05 stall left no trace.)
struct LogcatWriter {
    level: log::Level,
}

impl std::io::Write for LogcatWriter {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        // `fmt` writes one complete event per call, ending with `\n`.
        let text = String::from_utf8_lossy(buf);
        for line in text.lines() {
            match self.level {
                log::Level::Error => log::error!("{line}"),
                log::Level::Warn => log::warn!("{line}"),
                log::Level::Info => log::info!("{line}"),
                log::Level::Debug => log::debug!("{line}"),
                log::Level::Trace => log::trace!("{line}"),
            }
        }
        Ok(buf.len())
    }

    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

struct LogcatMakeWriter;

impl<'a> tracing_subscriber::fmt::MakeWriter<'a> for LogcatMakeWriter {
    type Writer = LogcatWriter;

    fn make_writer(&'a self) -> Self::Writer {
        LogcatWriter {
            level: log::Level::Info,
        }
    }

    fn make_writer_for(&'a self, meta: &tracing::Metadata<'_>) -> Self::Writer {
        let level = match *meta.level() {
            tracing::Level::ERROR => log::Level::Error,
            tracing::Level::WARN => log::Level::Warn,
            tracing::Level::INFO => log::Level::Info,
            tracing::Level::DEBUG => log::Level::Debug,
            tracing::Level::TRACE => log::Level::Trace,
        };
        LogcatWriter { level }
    }
}

/// Install the `tracing` subscriber once, so upstream `tracing` events
/// reach logcat. Idempotent: a second handle creation keeps the first.
fn init_tracing() {
    let _ = tracing_subscriber::fmt()
        .with_max_level(tracing::Level::INFO)
        .with_ansi(false)
        .with_writer(LogcatMakeWriter)
        .try_init();
}

/// Thread-safe handle wrapping the real `prism_core::manager::Core` inside a
/// dedicated Tokio runtime, for Android ForegroundService & Jetpack Compose
/// ViewModel consumption.
pub struct PrismCoreHandle {
    runtime: Arc<Runtime>,
    shared: Arc<Shared>,
}

impl PrismCoreHandle {
    pub fn new(data_dir: String, default_download_dir: String) -> Result<Self, PrismFfiError> {
        // Engine logs go to logcat: without a logger the Rust side is
        // completely silent on-device, so a stalled download leaves no trace
        // anywhere. `init_once` is idempotent across handle recreations.
        // `init_tracing` installs the subscriber that forwards upstream
        // prism-core `tracing` events (probe retries, engine errors) into
        // the same `log` stream.
        #[cfg(target_os = "android")]
        {
            android_logger::init_once(
                android_logger::Config::default()
                    .with_max_level(log::LevelFilter::Info)
                    .with_tag("prism-ffi"),
            );
        }
        init_tracing();

        let runtime = Arc::new(
            tokio::runtime::Builder::new_multi_thread()
                .enable_all()
                .worker_threads(4)
                .build()
                .map_err(|e| PrismFfiError::EngineFailure {
                    detail: e.to_string(),
                })?,
        );

        let data_path = PathBuf::from(&data_dir);
        let dl_path = PathBuf::from(&default_download_dir);

        // The real entry point. `ipc: false` (no browser native-messaging server)
        // and `clipboard: false` (no clipboard monitor) — both are desktop-only.
        // `Core::start` opens (or creates) prism.db, restores interrupted items
        // as Paused, creates the default queue/categories, and starts the
        // background loops (progress 4 Hz, checkpoints, queue ticks).
        let core = runtime
            .block_on(Core::start(CoreOptions {
                data_dir: data_path,
                ipc: false,
                clipboard: false,
            }))
            .map_err(|e| PrismFfiError::StorageError {
                detail: format!("{e:#}"),
            })?;
        log::info!("prism engine started");

        let bootstrap = core.bootstrap();
        let shared = Arc::new(Shared {
            core,
            download_dir: Mutex::new(dl_path),
            cache: Mutex::new(Cache {
                items: bootstrap
                    .items
                    .into_iter()
                    .map(|i| (i.id.clone(), i))
                    .collect(),
                progress: HashMap::new(),
                queues: bootstrap.queues,
                settings: bootstrap.settings,
            }),
            listener: Mutex::new(None),
        });

        // Forward the core's broadcast event stream to the Kotlin listener.
        let event_shared = Arc::clone(&shared);
        runtime.spawn(async move {
            event_loop(event_shared).await;
        });

        Ok(Self { runtime, shared })
    }

    pub fn set_listener(&self, listener: Box<dyn PrismProgressListener>) {
        let mut guard = self.shared.listener.lock().unwrap();
        *guard = Some(Arc::from(listener));
    }

    /// Switch the folder new downloads go to (public Downloads vs. app-private
    /// fallback). Does not move existing items.
    pub fn set_default_download_dir(&self, path: String) {
        let mut guard = self.shared.download_dir.lock().unwrap();
        *guard = PathBuf::from(path);
    }

    pub fn get_snapshot(&self) -> FfiSnapshot {
        build_snapshot(&self.shared)
    }

    /// Probe a URL the way the desktop "Download File" dialog does: `capture()`
    /// starts a background probe and the result arrives through `CaptureUpdated`
    /// events. There is no synchronous probe API in prism-core (`jobs::probe`
    /// is `pub(crate)`), so this polls the pending capture until the probe
    /// finishes (or the timeout hits) and then cancels the capture again —
    /// probing leaves no item behind; the real add happens in `add_download`.
    pub fn probe_url(&self, url: String) -> Result<FfiProbeResult, PrismFfiError> {
        let trimmed = url.trim().to_string();
        if trimmed.is_empty() {
            return Err(PrismFfiError::InvalidInput {
                detail: "empty url".to_string(),
            });
        }
        if trimmed.starts_with("magnet:") || is_torrent_url(&trimmed) {
            return Err(PrismFfiError::InvalidInput {
                detail: "magnet links and .torrent files go through add_magnet_or_torrent"
                    .to_string(),
            });
        }
        let core = self.shared.core.clone();
        self.runtime.block_on(async move {
            let info = core.capture(
                NewItem {
                    url: trimmed,
                    ..Default::default()
                },
                prism_core::events::CaptureSource::Manual,
            );
            let id = info.id.clone();
            // Fast path: the probe may already be done (e.g. a cached answer).
            let mut current = info;
            let deadline = tokio::time::Instant::now() + PROBE_TIMEOUT;
            while current.probing {
                if tokio::time::Instant::now() >= deadline {
                    core.cancel_capture(&id);
                    return Err(PrismFfiError::EngineFailure {
                        detail: "probe timed out".to_string(),
                    });
                }
                tokio::time::sleep(PROBE_POLL_INTERVAL).await;
                match core.pending_capture(&id) {
                    Some(updated) => current = updated,
                    // The capture went away (cancelled elsewhere): stop waiting.
                    None => {
                        return Err(PrismFfiError::EngineFailure {
                            detail: "probe was cancelled".to_string(),
                        });
                    }
                }
            }
            // The probe is a read-only peek: drop the pending capture again so
            // the list does not gain an item the user never confirmed.
            core.cancel_capture(&id);
            if let Some(err) = current.probe_error {
                return Err(PrismFfiError::EngineFailure { detail: err });
            }
            Ok(map_probe(&current))
        })
    }

    pub fn add_download(
        &self,
        url: String,
        filename: Option<String>,
        queue_id: Option<String>,
        threads: u32,
        start_immediately: bool,
    ) -> Result<FfiTask, PrismFfiError> {
        let trimmed = url.trim().to_string();
        if trimmed.is_empty() {
            return Err(PrismFfiError::InvalidInput {
                detail: "empty url".to_string(),
            });
        }
        if trimmed.starts_with("magnet:") {
            return Err(PrismFfiError::InvalidInput {
                detail: "magnet links go through add_magnet_or_torrent".to_string(),
            });
        }
        let core = self.shared.core.clone();
        let download_dir = self.shared.download_dir.lock().unwrap().clone();

        // A named queue must exist; "main" is the builtin queue.
        let queue = queue_id.and_then(|q| {
            let q = q.trim().to_string();
            if q.is_empty() {
                None
            } else {
                Some(q)
            }
        });
        if let Some(q) = &queue {
            if !core.queues().iter().any(|x| &x.id == q) {
                return Err(PrismFfiError::InvalidInput {
                    detail: format!("unknown queue: {q}"),
                });
            }
        }

        // A queue only admits items while it is running — and nothing in the
        // app ever starts one. A fresh "main" queue is created stopped
        // (`running = false`), so `StartMode::Queue` on it leaves the new
        // item at `Status::Idle` forever: `add_items` only marks it `Queued`
        // when the queue is running, and the 1 s admit tick only starts
        // `Queued` items. Start the queue here; that also flips any
        // previously stuck `Idle`/`Paused` items in it to `Queued`, so they
        // start too.
        if let Some(q) = &queue {
            if !core.queues().iter().any(|x| &x.id == q && x.running) {
                log::info!("starting queue {q} for new download");
                core.start_queue(q);
            }
        }

        let mode = match &queue {
            Some(q) => StartMode::Queue(q.clone()),
            None => {
                if start_immediately {
                    StartMode::Now
                } else {
                    StartMode::Later
                }
            }
        };

        let item = core
            .add_items(
                vec![NewItem {
                    url: trimmed,
                    file_name: filename.and_then(|f| {
                        let f = f.trim().to_string();
                        if f.is_empty() {
                            None
                        } else {
                            Some(f)
                        }
                    }),
                    // Explicit save dir: bypasses the category-subfolder default
                    // so files land exactly where the Android UI promised.
                    save_dir: Some(download_dir),
                    ..Default::default()
                }],
                mode,
            )?
            .pop()
            .ok_or_else(|| PrismFfiError::EngineFailure {
                detail: "nothing added".to_string(),
            })?;

        // Connections are not part of `NewItem` (they default to
        // `settings.downloads.default_connections`); patch them on the fresh
        // item. `update_item` live-adjusts a running job, so this is also
        // safe when the item already started.
        if threads != 0 {
            let patched = core.update_item(
                &item.id,
                ItemPatch {
                    connections: Some(threads.clamp(1, 32) as u8),
                    ..Default::default()
                },
            )?;
            return Ok(map_task_full(&core, &patched));
        }
        Ok(map_task_full(&core, &item))
    }

    pub fn add_magnet_or_torrent(
        &self,
        magnet_or_path: String,
        queue_id: Option<String>,
    ) -> Result<FfiTask, PrismFfiError> {
        let trimmed = magnet_or_path.trim().to_string();
        if trimmed.is_empty() {
            return Err(PrismFfiError::InvalidInput {
                detail: "empty magnet link or torrent path".to_string(),
            });
        }
        let core = self.shared.core.clone();
        let download_dir = self.shared.download_dir.lock().unwrap().clone();

        let (source, name) = if trimmed.starts_with("magnet:") {
            // The desktop names a magnet "magnet" until its metadata arrives
            // with the torrent's own name.
            (TorrentSource::Url(trimmed), "magnet".to_string())
        } else if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
            // An http(s) .torrent link: the torrent engine fetches it itself
            // (`TorrentSource::Url` covers magnets and .torrent URLs).
            let name = torrent_name_from_url(&trimmed);
            (TorrentSource::Url(trimmed), name)
        } else {
            // A local .torrent file. (A `content://` URI from the Android
            // share sheet is NOT a file path — the Kotlin side must copy it
            // to a real file first; see PrismBridge/MainActivity.)
            let bytes = std::fs::read(&trimmed).map_err(|e| PrismFfiError::InvalidInput {
                detail: format!("cannot read .torrent file {trimmed}: {e}"),
            })?;
            let name = PathBuf::from(&trimmed)
                .file_stem()
                .map(|s| s.to_string_lossy().into_owned())
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "torrent".to_string());
            (TorrentSource::File(bytes), name)
        };

        let queue = queue_id.and_then(|q| {
            let q = q.trim().to_string();
            if q.is_empty() {
                None
            } else {
                Some(q)
            }
        });
        if let Some(q) = &queue {
            if !core.queues().iter().any(|x| &x.id == q) {
                return Err(PrismFfiError::InvalidInput {
                    detail: format!("unknown queue: {q}"),
                });
            }
        }
        // Same queue trap as `add_download`: a stopped queue never admits
        // items, so start it before filing the torrent under it.
        if let Some(q) = &queue {
            if !core.queues().iter().any(|x| &x.id == q && x.running) {
                log::info!("starting queue {q} for new torrent");
                core.start_queue(q);
            }
        }
        let mode = match &queue {
            Some(q) => StartMode::Queue(q.clone()),
            None => StartMode::Now,
        };

        let item = core.add_torrent(source, name, None, None, Some(download_dir), None, mode)?;
        Ok(map_task_full(&core, &item))
    }

    pub fn pause_task(&self, task_id: String) -> Result<(), PrismFfiError> {
        // `pause_items` is infallible (unknown ids are ignored).
        self.shared.core.pause_items(&[task_id]);
        Ok(())
    }

    pub fn resume_task(&self, task_id: String) -> Result<(), PrismFfiError> {
        // `start_items` is infallible; a failed start surfaces as
        // `Failed` on the item + a `Failed` event instead of an error here.
        self.shared.core.start_items(&[task_id]);
        Ok(())
    }

    pub fn delete_task(&self, task_id: String, delete_file: bool) -> Result<(), PrismFfiError> {
        let core = self.shared.core.clone();
        self.runtime.block_on(async move {
            // `permanent: true` skips the desktop trash (`use_trash`): on
            // mobile, delete means the row goes away at once.
            core.delete_items(&[task_id], delete_file, true).await
        })?;
        Ok(())
    }

    pub fn set_global_speed_limit(&self, kbps: u64) -> Result<(), PrismFfiError> {
        // `update_settings` deep-merges the patch into `Settings` and pushes
        // the new limit to the engine/torrent limiters immediately.
        // `kbps` is KiB/s; 0 disables the limiter.
        let patch = serde_json::json!({
            "downloads": {
                "speedLimit": kbps.saturating_mul(1024),
                "speedLimiterEnabled": kbps > 0
            }
        });
        let settings = self.shared.core.update_settings(&patch)?;
        let mut cache = self.shared.cache.lock().unwrap();
        cache.settings = settings;
        Ok(())
    }

    pub fn update_queue_config(
        &self,
        queue_id: String,
        max_concurrent: u32,
        speed_limit_kbps: u64,
        schedule_enabled: bool,
        schedule_start: String,
        schedule_stop: String,
    ) -> Result<(), PrismFfiError> {
        // `upsert_queue` takes a whole `Queue`, so read-modify-write the
        // stored one and keep the fields this call does not touch (days,
        // once_date, retry_failed, on_complete, wake).
        let mut queues = self.shared.core.queues();
        let pos = queues
            .iter()
            .position(|q| q.id == queue_id)
            .ok_or_else(|| PrismFfiError::InvalidInput {
                detail: format!("unknown queue: {queue_id}"),
            })?;
        let mut q = queues.remove(pos);
        // `upsert_queue` clamps to 1..=32 itself.
        q.max_concurrent = max_concurrent;
        q.speed_limit = speed_limit_kbps.saturating_mul(1024);
        q.schedule.enabled = schedule_enabled;
        q.schedule.start_time = nonempty(schedule_start);
        q.schedule.stop_time = nonempty(schedule_stop);
        let updated = self.shared.core.upsert_queue(q)?;
        let mut cache = self.shared.cache.lock().unwrap();
        cache.queues = updated;
        Ok(())
    }
}

/// The event-forwarding task: turns the core's broadcast stream into cache
/// updates + Kotlin listener callbacks.
async fn event_loop(shared: Arc<Shared>) {
    let mut rx = shared.core.subscribe();
    loop {
        match rx.recv().await {
            Ok(evt) => handle_event(&shared, evt),
            Err(broadcast::error::RecvError::Lagged(_)) => {
                // Missed events: rebuild the cache from scratch.
                resync(&shared);
            }
            Err(broadcast::error::RecvError::Closed) => break,
        }
    }
}

fn resync(shared: &Arc<Shared>) {
    let bootstrap = shared.core.bootstrap();
    {
        let mut cache = shared.cache.lock().unwrap();
        cache.items = bootstrap
            .items
            .into_iter()
            .map(|i| (i.id.clone(), i))
            .collect();
        cache.queues = bootstrap.queues;
        cache.settings = bootstrap.settings;
    }
    emit_snapshot(shared);
}

fn handle_event(shared: &Arc<Shared>, evt: CoreEvent) {
    match evt {
        CoreEvent::Progress(list) => {
            {
                let mut cache = shared.cache.lock().unwrap();
                for p in list {
                    // Mirror `progress_tick`: the core already wrote the live
                    // numbers into its own state items; keep our copy in sync.
                    if let Some(item) = cache.items.get_mut(&p.id) {
                        item.downloaded = p.downloaded;
                        if let Some(size) = p.size {
                            item.size = Some(size);
                        }
                        if item.status != p.status && p.status.is_active() {
                            item.status = p.status;
                        }
                    }
                    cache.progress.insert(p.id.clone(), p);
                }
            }
            emit_snapshot(shared);
        }
        CoreEvent::ItemsAdded(items) => {
            {
                let mut cache = shared.cache.lock().unwrap();
                for item in items {
                    cache.items.insert(item.id.clone(), item);
                }
            }
            emit_snapshot(shared);
        }
        CoreEvent::ItemUpdated(item) => {
            {
                let mut cache = shared.cache.lock().unwrap();
                cache.items.insert(item.id.clone(), item);
            }
            emit_snapshot(shared);
        }
        CoreEvent::ItemsRemoved(ids) => {
            {
                let mut cache = shared.cache.lock().unwrap();
                for id in &ids {
                    cache.items.remove(id);
                    cache.progress.remove(id);
                }
            }
            emit_snapshot(shared);
        }
        CoreEvent::Completed(item) => {
            let (id, filename, path) = (item.id.clone(), item.file_name.clone(), item.path());
            {
                let mut cache = shared.cache.lock().unwrap();
                cache.items.insert(item.id.clone(), item);
                cache.progress.remove(&id);
            }
            if let Some(cb) = current_listener(shared) {
                cb.on_task_completed(id, filename, path.to_string_lossy().into_owned());
            }
            emit_snapshot(shared);
        }
        CoreEvent::Failed(item) => {
            let (id, reason) = (
                item.id.clone(),
                item.error.clone().unwrap_or_else(|| "download failed".to_string()),
            );
            {
                let mut cache = shared.cache.lock().unwrap();
                cache.items.insert(item.id.clone(), item);
                cache.progress.remove(&id);
            }
            if let Some(cb) = current_listener(shared) {
                cb.on_task_failed(id, reason);
            }
            emit_snapshot(shared);
        }
        CoreEvent::QueuesChanged(queues) => {
            {
                let mut cache = shared.cache.lock().unwrap();
                cache.queues = queues;
            }
            emit_snapshot(shared);
        }
        CoreEvent::SettingsChanged(settings) => {
            {
                let mut cache = shared.cache.lock().unwrap();
                cache.settings = *settings;
            }
            emit_snapshot(shared);
        }
        // Capture/probe, video, batch, grabber, tray and power-action events
        // have no Android UI yet; the probe waiter uses `pending_capture()`
        // polling instead of listening here.
        _ => {}
    }
}

fn current_listener(shared: &Arc<Shared>) -> Option<Arc<dyn PrismProgressListener>> {
    shared.listener.lock().unwrap().clone()
}

fn emit_snapshot(shared: &Arc<Shared>) {
    if let Some(cb) = current_listener(shared) {
        cb.on_snapshot_updated(build_snapshot(shared));
    }
}

/// Build the snapshot the Kotlin UI renders. Live numbers come from the
/// latest `Progress` (or from `item_details` for running items); segments
/// come from `item_details` and are therefore only filled for running items
/// — for idle/paused/finished rows the bar falls back to downloaded/total.
fn build_snapshot(shared: &Arc<Shared>) -> FfiSnapshot {
    let (mut items, queues, settings) = {
        let cache = shared.cache.lock().unwrap();
        (
            cache.items.values().cloned().collect::<Vec<_>>(),
            cache.queues.clone(),
            cache.settings.clone(),
        )
    };
    items.sort_by_key(|i| i.added_at);
    let progress = {
        let cache = shared.cache.lock().unwrap();
        cache.progress.clone()
    };
    let tasks = items
        .iter()
        .map(|item| {
            let mut task = map_task(item, progress.get(&item.id));
            if item.status.is_active() {
                if let Some(details) = shared.core.item_details(&item.id) {
                    task.segments = details
                        .segments
                        .iter()
                        .enumerate()
                        .map(|(i, s)| map_segment(s, i))
                        .collect();
                    if let Some(p) = details.progress {
                        task.downloaded_bytes = p.downloaded;
                        if let Some(size) = p.size {
                            task.total_bytes = size;
                        }
                        task.speed_bps = p.speed;
                        task.eta_seconds = p.eta_secs.map(|s| s as i64);
                        task.detail = p.detail.clone();
                    }
                }
            }
            task
        })
        .collect();
    FfiSnapshot {
        tasks,
        queues: queues.iter().map(map_queue).collect(),
        global_speed_limit_kbps: settings.downloads.speed_limit / 1024,
        default_threads: settings.downloads.default_connections as u32,
    }
}

fn map_task(item: &DownloadItem, progress: Option<&Progress>) -> FfiTask {
    let (downloaded, total, speed, eta) = match progress {
        Some(p) => (
            p.downloaded,
            p.size.or(item.size).unwrap_or(0),
            p.speed,
            p.eta_secs.map(|s| s as i64),
        ),
        None => (item.downloaded, item.size.unwrap_or(0), 0, None),
    };
    FfiTask {
        id: item.id.clone(),
        url: item.url.clone(),
        filename: item.file_name.clone(),
        save_path: item.path().to_string_lossy().into_owned(),
        total_bytes: total,
        downloaded_bytes: downloaded,
        status: item.status.as_str().to_string(),
        category: item.category.clone(),
        // `None` = not in any queue (the old scaffold's `"main"` default does
        // not exist in the real core; the UI passes "main" explicitly).
        queue_id: item.queue_id.clone().unwrap_or_default(),
        threads: item.connections as u32,
        supports_ranges: item.resumable.unwrap_or(false),
        speed_bps: speed,
        eta_seconds: eta,
        error_message: item.error.clone(),
        detail: progress.and_then(|p| p.detail.clone()),
        segments: Vec::new(),
    }
}

/// Same as `map_task`, but fills segments for a just-added item (usually
/// empty until the job starts producing them).
fn map_task_full(core: &Core, item: &DownloadItem) -> FfiTask {
    let mut task = map_task(item, None);
    if item.status.is_active() {
        if let Some(details) = core.item_details(&item.id) {
            task.segments = details
                .segments
                .iter()
                .enumerate()
                .map(|(i, s)| map_segment(s, i))
                .collect();
        }
    }
    task
}

fn map_segment(s: &SegmentInfo, index: usize) -> FfiSegment {
    FfiSegment {
        index: index as u32,
        start_byte: s.start,
        end_byte: s.end,
        current_byte: s.pos,
        status: s.state.clone(),
        speed_bps: s.speed,
    }
}

fn map_queue(q: &Queue) -> FfiQueue {
    FfiQueue {
        id: q.id.clone(),
        name: q.name.clone(),
        max_concurrent: q.max_concurrent,
        speed_limit_kbps: q.speed_limit / 1024,
        schedule_enabled: q.schedule.enabled,
        schedule_start: q.schedule.start_time.clone().unwrap_or_default(),
        schedule_stop: q.schedule.stop_time.clone().unwrap_or_default(),
    }
}

fn map_probe(info: &prism_core::events::CaptureInfo) -> FfiProbeResult {
    FfiProbeResult {
        final_url: info.final_url.clone().unwrap_or_else(|| info.url.clone()),
        filename: info.file_name.clone(),
        total_bytes: info.size.unwrap_or(0),
        supports_ranges: info.resumable.unwrap_or(false),
        mime_type: info.mime.clone().unwrap_or_default(),
        category: info.category.clone(),
    }
}

fn is_torrent_url(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    let path = lower.split(['?', '#']).next().unwrap_or("");
    path.ends_with(".torrent")
}

fn torrent_name_from_url(url: &str) -> String {
    let path = url.split(['?', '#']).next().unwrap_or(url);
    let last = path.rsplit('/').next().unwrap_or("");
    let name = last
        .strip_suffix(".torrent")
        .or_else(|| last.strip_suffix(".TORRENT"))
        .unwrap_or(last);
    let name = percent_decode(name);
    if name.is_empty() {
        "torrent".to_string()
    } else {
        name
    }
}

fn percent_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(b) = u8::from_str_radix(&s[i + 1..i + 3], 16) {
                out.push(b);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn nonempty(s: String) -> Option<String> {
    let s = s.trim().to_string();
    if s.is_empty() {
        None
    } else {
        Some(s)
    }
}
