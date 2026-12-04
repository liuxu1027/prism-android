//! Minimal stand-in for the `arboard` clipboard crate, used only for
//! Android builds (see the `[patch.crates-io]` section in
//! `rust/prism-ffi/Cargo.toml`).
//!
//! Real arboard has no Android backend: its `platform` module is empty
//! on Android targets, so it cannot compile there. prism-core uses it
//! only for the desktop clipboard monitor (`clipboard.rs`), which is
//! disabled on Android (`clipboard: false`), so this stub only needs the
//! methods that file calls. `new()` always reports unavailable, and the
//! monitor disables itself with a warning.

use std::borrow::Cow;
use std::fmt;

/// Clipboard error. Only produced by this stub; never a real failure.
#[derive(Debug)]
pub struct Error(String);

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for Error {}

/// Clipboard handle. Always unavailable on Android.
pub struct Clipboard;

impl Clipboard {
    /// Always returns `Err`: there is no clipboard backend on Android.
    pub fn new() -> Result<Self, Error> {
        Err(Error("clipboard not available on Android".into()))
    }

    /// Unreachable in practice (`new()` always fails); kept for API parity.
    pub fn get_text(&mut self) -> Result<String, Error> {
        Err(Error("clipboard not available on Android".into()))
    }

    /// Unreachable in practice (`new()` always fails); kept for API parity.
    pub fn set_text<'a, T: Into<Cow<'a, str>>>(&mut self, _text: T) -> Result<(), Error> {
        Err(Error("clipboard not available on Android".into()))
    }
}
