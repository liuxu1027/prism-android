// Thin wrapper around UniFFI's CLI entry point, so
// `cargo run --features=uniffi/cli --bin uniffi-bindgen generate ...` works
// (see build-android.sh). UniFFI 0.28 does not ship a `uniffi-bindgen`
// binary of its own; the CLI is only available as the library function
// `uniffi::uniffi_bindgen_main()`.
fn main() {
    uniffi::uniffi_bindgen_main()
}
