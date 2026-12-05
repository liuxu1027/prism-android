//! API-compatible replacement for `rustls-platform-verifier` 0.7.
//!
//! Only the surface reqwest 0.13.5 actually uses is provided:
//! `Verifier::new` / `Verifier::new_with_extra_roots`, plus
//! `BuilderVerifierExt` / `ConfigVerifierExt` for completeness.
//!
//! Verification is done by rustls' own `WebPkiServerVerifier` against the
//! Mozilla root bundle (`webpki-roots`), i.e. the same trust material mdm
//! uses. The real crate's Android implementation instead calls into the
//! JVM (`org.rustls.platformverifier.CertificateVerifier`) and panics on
//! first use when its `android::init_*` was never called — which is exactly
//! what happened here (tracker announces died silently inside a tokio task).

use std::fmt::Debug;
use std::sync::Arc;

use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::client::{WebPkiServerVerifier, WantsClientCert};
use rustls::pki_types;
use rustls::{
    ClientConfig, ConfigBuilder, DigitallySignedStruct, Error as TlsError, OtherError,
    SignatureScheme, WantsVerifier,
};
use rustls::crypto::CryptoProvider;

/// A TLS certificate verifier backed by the Mozilla root bundle.
#[derive(Debug)]
pub struct Verifier {
    inner: Arc<WebPkiServerVerifier>,
}

impl Verifier {
    /// Creates a verifier against the Mozilla root bundle.
    pub fn new(crypto_provider: Arc<CryptoProvider>) -> Result<Self, TlsError> {
        Self::new_inner([], crypto_provider)
    }

    /// Creates a verifier against the Mozilla root bundle plus extra roots.
    pub fn new_with_extra_roots(
        extra_roots: impl IntoIterator<Item = pki_types::CertificateDer<'static>>,
        crypto_provider: Arc<CryptoProvider>,
    ) -> Result<Self, TlsError> {
        Self::new_inner(extra_roots, crypto_provider)
    }

    fn new_inner(
        extra_roots: impl IntoIterator<Item = pki_types::CertificateDer<'static>>,
        crypto_provider: Arc<CryptoProvider>,
    ) -> Result<Self, TlsError> {
        let mut root_store = rustls::RootCertStore::empty();
        // webpki-roots 1.x: TLS_SERVER_ROOTS is &[TrustAnchor]; RootCertStore
        // implements Extend<TrustAnchor>. (NOT add_parsable_certificates,
        // which needs CertificateDer and fails to compile here.)
        root_store.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
        for cert in extra_roots {
            root_store.add(cert)?;
        }
        Ok(Self {
            // build() already returns Arc<WebPkiServerVerifier> in rustls 0.23.
            inner: WebPkiServerVerifier::builder_with_provider(root_store.into(), crypto_provider)
                .build()
                .map_err(|e| TlsError::Other(OtherError(Arc::new(e))))?,
        })
    }
}

impl ServerCertVerifier for Verifier {
    fn verify_server_cert(
        &self,
        end_entity: &pki_types::CertificateDer<'_>,
        intermediates: &[pki_types::CertificateDer<'_>],
        server_name: &pki_types::ServerName,
        ocsp_response: &[u8],
        now: pki_types::UnixTime,
    ) -> Result<ServerCertVerified, TlsError> {
        self.inner
            .verify_server_cert(end_entity, intermediates, server_name, ocsp_response, now)
    }

    fn verify_tls12_signature(
        &self,
        message: &[u8],
        cert: &pki_types::CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, TlsError> {
        self.inner.verify_tls12_signature(message, cert, dss)
    }

    fn verify_tls13_signature(
        &self,
        message: &[u8],
        cert: &pki_types::CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, TlsError> {
        self.inner.verify_tls13_signature(message, cert, dss)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.inner.supported_verify_schemes()
    }
}

/// Extension trait to configure a [`ClientConfig`] with this verifier.
pub trait BuilderVerifierExt {
    fn with_platform_verifier(
        self,
    ) -> Result<ConfigBuilder<ClientConfig, WantsClientCert>, rustls::Error>;
}

impl BuilderVerifierExt for ConfigBuilder<ClientConfig, WantsVerifier> {
    fn with_platform_verifier(
        self,
    ) -> Result<ConfigBuilder<ClientConfig, WantsClientCert>, rustls::Error> {
        let verifier = Verifier::new(self.crypto_provider().clone())?;
        Ok(self
            .dangerous()
            .with_custom_certificate_verifier(Arc::new(verifier)))
    }
}

/// Extension trait to build a [`ClientConfig`] with this verifier.
pub trait ConfigVerifierExt {
    fn with_platform_verifier() -> Result<ClientConfig, rustls::Error>;
}

impl ConfigVerifierExt for ClientConfig {
    fn with_platform_verifier() -> Result<ClientConfig, rustls::Error> {
        Ok(ClientConfig::builder()
            .with_platform_verifier()?
            .with_no_client_auth())
    }
}