use crate::lcu::lockfile::LcuCredentials;
use crate::lcu::models::{
    LcuChampSelectSession, LcuGameflowSession, LcuPerkInfo, LcuPerkStyle, LcuPerksInventory,
    LcuReadyCheck, LcuRunePage,
};
use base64::engine::general_purpose::STANDARD as BASE64;
use base64::Engine;
use reqwest::header::{HeaderMap, HeaderValue, AUTHORIZATION};
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::{ClientConfig, DigitallySignedStruct, Error as RustlsError, SignatureScheme};
use serde::de::DeserializeOwned;
use serde::Serialize;
use std::net::{IpAddr, Ipv4Addr};
use std::sync::Arc;
use std::time::Duration;

#[derive(Debug)]
struct LoopbackLcuCertVerifier;

impl LoopbackLcuCertVerifier {
    fn is_loopback_127(server_name: &ServerName<'_>) -> bool {
        matches!(
            server_name,
            ServerName::IpAddress(ip) if IpAddr::from(*ip) == IpAddr::V4(Ipv4Addr::LOCALHOST)
        )
    }
}

impl ServerCertVerifier for LoopbackLcuCertVerifier {
    fn verify_server_cert(
        &self,
        _end_entity: &CertificateDer<'_>,
        _intermediates: &[CertificateDer<'_>],
        server_name: &ServerName<'_>,
        _ocsp_response: &[u8],
        _now: UnixTime,
    ) -> Result<ServerCertVerified, RustlsError> {
        if Self::is_loopback_127(server_name) {
            Ok(ServerCertVerified::assertion())
        } else {
            Err(RustlsError::General(
                "Refusing self-signed cert for non-loopback host".to_string(),
            ))
        }
    }

    #[allow(deprecated)]
    fn verify_tls12_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, RustlsError> {
        let provider = rustls::crypto::ring::default_provider();
        rustls::crypto::verify_tls12_signature(
            message,
            cert,
            dss,
            &provider.signature_verification_algorithms,
        )
    }

    #[allow(deprecated)]
    fn verify_tls13_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, RustlsError> {
        let provider = rustls::crypto::ring::default_provider();
        rustls::crypto::verify_tls13_signature(
            message,
            cert,
            dss,
            &provider.signature_verification_algorithms,
        )
    }

    #[allow(deprecated)]
    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        rustls::crypto::ring::default_provider()
            .signature_verification_algorithms
            .supported_schemes()
    }
}

#[allow(deprecated)]
pub fn build_loopback_tls_config() -> ClientConfig {
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    ClientConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .expect("valid TLS protocol versions")
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(LoopbackLcuCertVerifier))
        .with_no_client_auth()
}

pub fn build_basic_auth_header(password: &str) -> String {
    let encoded = BASE64.encode(format!("riot:{password}"));
    format!("Basic {encoded}")
}

#[derive(Debug, Clone)]
pub struct LcuHttpClient {
    base_url: String,
    client: reqwest::Client,
}

#[derive(Debug, thiserror::Error)]
pub enum LcuHttpError {
    #[error("LCU HTTP transport error: {0}")]
    Transport(reqwest::Error),
    #[error("LCU response decode error: {0}")]
    Decode(String),
    #[error("LCU returned status {status}: {body}")]
    Status { status: u16, body: String },
}

impl From<reqwest::Error> for LcuHttpError {
    fn from(err: reqwest::Error) -> Self {
        if err.is_decode() {
            Self::Decode(err.to_string())
        } else {
            Self::Transport(err)
        }
    }
}

impl LcuHttpClient {
    pub fn from_credentials(creds: &LcuCredentials) -> Result<Self, String> {
        let auth_str = build_basic_auth_header(&creds.password);
        let mut headers = HeaderMap::new();
        let auth_val = HeaderValue::from_str(&auth_str)
            .map_err(|e| format!("Invalid Basic auth header: {e}"))?;
        headers.insert(AUTHORIZATION, auth_val);

        let client = reqwest::Client::builder()
            .default_headers(headers)
            .use_preconfigured_tls(build_loopback_tls_config())
            .timeout(Duration::from_secs(5))
            .no_proxy()
            .build()
            .map_err(|e| format!("Failed to build LCU reqwest client: {e}"))?;

        Ok(Self {
            base_url: format!("https://127.0.0.1:{}", creds.port),
            client,
        })
    }

    async fn get_json<T: DeserializeOwned>(&self, path: &str) -> Result<T, LcuHttpError> {
        let url = format!("{}{}", self.base_url, path);
        let resp = self.client.get(url).send().await?;
        let status = resp.status();
        if !status.is_success() {
            let body = resp.text().await.unwrap_or_default();
            return Err(LcuHttpError::Status {
                status: status.as_u16(),
                body,
            });
        }
        Ok(resp.json::<T>().await?)
    }

    async fn post_empty(&self, path: &str) -> Result<(), LcuHttpError> {
        let url = format!("{}{}", self.base_url, path);
        let resp = self.client.post(url).send().await?;
        let status = resp.status();
        if !status.is_success() {
            let body = resp.text().await.unwrap_or_default();
            return Err(LcuHttpError::Status {
                status: status.as_u16(),
                body,
            });
        }
        Ok(())
    }

    async fn post_json<B: Serialize, T: DeserializeOwned>(
        &self,
        path: &str,
        body: &B,
    ) -> Result<T, LcuHttpError> {
        let url = format!("{}{}", self.base_url, path);
        let resp = self.client.post(url).json(body).send().await?;
        let status = resp.status();
        if !status.is_success() {
            let text = resp.text().await.unwrap_or_default();
            return Err(LcuHttpError::Status {
                status: status.as_u16(),
                body: text,
            });
        }
        Ok(resp.json::<T>().await?)
    }

    async fn patch_json<B: Serialize>(&self, path: &str, body: &B) -> Result<(), LcuHttpError> {
        let url = format!("{}{}", self.base_url, path);
        let resp = self.client.patch(url).json(body).send().await?;
        let status = resp.status();
        if !status.is_success() {
            let text = resp.text().await.unwrap_or_default();
            return Err(LcuHttpError::Status {
                status: status.as_u16(),
                body: text,
            });
        }
        Ok(())
    }

    async fn put_json<B: Serialize>(&self, path: &str, body: &B) -> Result<(), LcuHttpError> {
        let url = format!("{}{}", self.base_url, path);
        let resp = self.client.put(url).json(body).send().await?;
        let status = resp.status();
        if !status.is_success() {
            let text = resp.text().await.unwrap_or_default();
            return Err(LcuHttpError::Status {
                status: status.as_u16(),
                body: text,
            });
        }
        Ok(())
    }

    async fn delete(&self, path: &str) -> Result<(), LcuHttpError> {
        let url = format!("{}{}", self.base_url, path);
        let resp = self.client.delete(url).send().await?;
        let status = resp.status();
        if !status.is_success() {
            let text = resp.text().await.unwrap_or_default();
            return Err(LcuHttpError::Status {
                status: status.as_u16(),
                body: text,
            });
        }
        Ok(())
    }

    // --- Snapshot Hydration GETs ---

    pub async fn get_gameflow_phase(&self) -> Result<String, LcuHttpError> {
        self.get_json("/lol-gameflow/v1/gameflow-phase").await
    }

    pub async fn get_gameflow_session(&self) -> Result<LcuGameflowSession, LcuHttpError> {
        self.get_json("/lol-gameflow/v1/session").await
    }

    pub async fn get_ready_check(&self) -> Result<LcuReadyCheck, LcuHttpError> {
        self.get_json("/lol-matchmaking/v1/ready-check").await
    }

    pub async fn get_champ_select_session(&self) -> Result<LcuChampSelectSession, LcuHttpError> {
        self.get_json("/lol-champ-select/v1/session").await
    }

    pub async fn get_pickable_champion_ids(&self) -> Result<Vec<i64>, LcuHttpError> {
        self.get_json("/lol-champ-select/v1/pickable-champion-ids")
            .await
    }

    pub async fn get_bannable_champion_ids(&self) -> Result<Vec<i64>, LcuHttpError> {
        self.get_json("/lol-champ-select/v1/bannable-champion-ids")
            .await
    }

    pub async fn get_subset_champion_list(&self) -> Result<Vec<i64>, LcuHttpError> {
        match self
            .get_json("/lol-lobby-team-builder/champ-select/v1/subset-champion-list")
            .await
        {
            Ok(ids) => Ok(ids),
            Err(LcuHttpError::Status { status: 404, .. }) => {
                self.get_json("/lol-champ-select/v1/subset-champion-list")
                    .await
            }
            Err(e) => Err(e),
        }
    }

    pub async fn get_rune_pages(&self) -> Result<Vec<LcuRunePage>, LcuHttpError> {
        self.get_json("/lol-perks/v1/pages").await
    }

    pub async fn get_current_rune_page(&self) -> Result<LcuRunePage, LcuHttpError> {
        self.get_json("/lol-perks/v1/currentpage").await
    }

    pub async fn get_perks_inventory(&self) -> Result<LcuPerksInventory, LcuHttpError> {
        self.get_json("/lol-perks/v1/inventory").await
    }

    pub async fn get_perk_styles(&self) -> Result<Vec<LcuPerkStyle>, LcuHttpError> {
        self.get_json("/lol-perks/v1/styles").await
    }

    pub async fn get_perks(&self) -> Result<Vec<LcuPerkInfo>, LcuHttpError> {
        self.get_json("/lol-perks/v1/perks").await
    }

    // --- Pre-Game User-Triggered Writes ---

    pub async fn ready_check_accept(&self) -> Result<(), LcuHttpError> {
        self.post_empty("/lol-matchmaking/v1/ready-check/accept")
            .await
    }

    pub async fn ready_check_decline(&self) -> Result<(), LcuHttpError> {
        self.post_empty("/lol-matchmaking/v1/ready-check/decline")
            .await
    }

    pub async fn patch_champ_select_action(
        &self,
        action_id: i64,
        champion_id: i64,
        completed: bool,
    ) -> Result<(), LcuHttpError> {
        #[derive(Serialize)]
        #[serde(rename_all = "camelCase")]
        struct Body {
            champion_id: i64,
            completed: bool,
        }
        self.patch_json(
            &format!("/lol-champ-select/v1/session/actions/{action_id}"),
            &Body {
                champion_id,
                completed,
            },
        )
        .await
    }

    pub async fn patch_my_selection_spells(
        &self,
        spell1_id: i64,
        spell2_id: i64,
    ) -> Result<(), LcuHttpError> {
        #[derive(Serialize)]
        #[serde(rename_all = "camelCase")]
        struct Body {
            spell1_id: i64,
            spell2_id: i64,
        }
        self.patch_json(
            "/lol-champ-select/v1/session/my-selection",
            &Body {
                spell1_id,
                spell2_id,
            },
        )
        .await
    }

    pub async fn respond_pick_order_swap(
        &self,
        swap_id: i64,
        action: &str,
    ) -> Result<(), LcuHttpError> {
        let session_path =
            format!("/lol-champ-select/v1/session/pick-order-swaps/{swap_id}/{action}");
        match self.post_empty(&session_path).await {
            Ok(()) => Ok(()),
            Err(LcuHttpError::Status { status: 404, .. }) => {
                self.post_empty(&format!(
                    "/lol-champ-select/v1/pick-order-swaps/{swap_id}/{action}"
                ))
                .await
            }
            Err(e) => Err(e),
        }
    }

    pub async fn respond_trade(&self, trade_id: i64, action: &str) -> Result<(), LcuHttpError> {
        self.post_empty(&format!(
            "/lol-champ-select/v1/session/trades/{trade_id}/{action}"
        ))
        .await
    }

    pub async fn bench_swap(&self, champion_id: i64) -> Result<(), LcuHttpError> {
        self.post_empty(&format!(
            "/lol-champ-select/v1/session/bench/swap/{champion_id}"
        ))
        .await
    }

    pub async fn reroll_champion(&self) -> Result<(), LcuHttpError> {
        self.post_empty("/lol-champ-select/v1/session/my-selection/reroll")
            .await
    }

    pub async fn select_rune_page(&self, page_id: i64) -> Result<(), LcuHttpError> {
        self.put_json("/lol-perks/v1/currentpage", &page_id).await
    }

    pub async fn delete_rune_page(&self, page_id: i64) -> Result<(), LcuHttpError> {
        self.delete(&format!("/lol-perks/v1/pages/{page_id}")).await
    }

    pub async fn create_rune_page(
        &self,
        name: &str,
        primary_style_id: i64,
        sub_style_id: i64,
        selected_perk_ids: &[i64],
        current: bool,
    ) -> Result<LcuRunePage, LcuHttpError> {
        #[derive(Serialize)]
        #[serde(rename_all = "camelCase")]
        struct Body<'a> {
            name: &'a str,
            primary_style_id: i64,
            sub_style_id: i64,
            selected_perk_ids: &'a [i64],
            current: bool,
        }
        self.post_json(
            "/lol-perks/v1/pages",
            &Body {
                name,
                primary_style_id,
                sub_style_id,
                selected_perk_ids,
                current,
            },
        )
        .await
    }
}
