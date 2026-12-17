use crate::config::{write_private_file, AppPaths};
use axum_server::tls_rustls::RustlsConfig;
use rcgen::{CertificateParams, DnType, KeyPair, SanType, PKCS_ECDSA_P256_SHA256};
use rustls_pki_types::{pem::PemObject, CertificateDer};
use sha2::{Digest, Sha256};
use std::fs;
use std::net::{IpAddr, Ipv4Addr};
use std::time::{Duration, SystemTime};

#[derive(Debug, Clone)]
pub struct LanTlsIdentity {
    pub cert_pem: String,
    pub key_pem: String,
    pub fingerprint_sha256: String,
}

pub fn primary_lan_ipv4() -> String {
    match local_ip_address::local_ip() {
        Ok(IpAddr::V4(v4)) => v4.to_string(),
        _ => "127.0.0.1".to_string(),
    }
}

fn collect_local_ipv4_addrs() -> Vec<Ipv4Addr> {
    let mut ips = vec![Ipv4Addr::LOCALHOST];
    if let Ok(ifaces) = local_ip_address::list_afinet_netifas() {
        for (_, ip) in ifaces {
            if let IpAddr::V4(v4) = ip {
                if !ips.contains(&v4) && !v4.is_unspecified() {
                    ips.push(v4);
                }
            }
        }
    }
    if let Ok(IpAddr::V4(primary)) = local_ip_address::local_ip() {
        if !ips.contains(&primary) {
            ips.push(primary);
        }
    }
    ips
}

pub fn compute_der_fingerprint_sha256(cert_der: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(cert_der);
    hex::encode_upper(hasher.finalize())
}

pub fn load_or_create_tls_identity(paths: &AppPaths) -> Result<LanTlsIdentity, String> {
    if paths.cert_file.exists() && paths.key_file.exists() {
        let cert_pem = fs::read_to_string(&paths.cert_file)
            .map_err(|e| format!("Failed to read tls_cert.pem: {e}"))?;
        let key_pem = fs::read_to_string(&paths.key_file)
            .map_err(|e| format!("Failed to read tls_key.pem: {e}"))?;
        let der = CertificateDer::from_pem_slice(cert_pem.as_bytes())
            .map_err(|e| format!("Failed to parse persisted certificate PEM: {e}"))?;
        let fingerprint_sha256 = compute_der_fingerprint_sha256(der.as_ref());
        return Ok(LanTlsIdentity {
            cert_pem,
            key_pem,
            fingerprint_sha256,
        });
    }

    let mut params = CertificateParams::default();
    params
        .distinguished_name
        .push(DnType::CommonName, "LoL LAN Companion");
    params
        .distinguished_name
        .push(DnType::OrganizationName, "LoL Remote");

    let now = SystemTime::now();
    params.not_before = (now - Duration::from_secs(86_400)).into();
    params.not_after = (now + Duration::from_secs(3650 * 86_400)).into();

    params.subject_alt_names.push(SanType::DnsName(
        "lolremote.local"
            .try_into()
            .map_err(|e| format!("Invalid DNS SAN: {e}"))?,
    ));
    for ip in collect_local_ipv4_addrs() {
        params.subject_alt_names.push(SanType::IpAddress(IpAddr::V4(ip)));
    }

    let key_pair = KeyPair::generate_for(&PKCS_ECDSA_P256_SHA256)
        .map_err(|e| format!("Failed to generate ECDSA P-256 keypair: {e}"))?;
    let cert = params
        .self_signed(&key_pair)
        .map_err(|e| format!("Failed to self-sign X.509 cert: {e}"))?;

    let cert_pem = cert.pem();
    let key_pem = key_pair.serialize_pem();
    let fingerprint_sha256 = compute_der_fingerprint_sha256(cert.der().as_ref());

    write_private_file(&paths.cert_file, cert_pem.as_bytes())?;
    write_private_file(&paths.key_file, key_pem.as_bytes())?;

    Ok(LanTlsIdentity {
        cert_pem,
        key_pem,
        fingerprint_sha256,
    })
}

pub async fn build_axum_rustls_config(tls: &LanTlsIdentity) -> Result<RustlsConfig, String> {
    RustlsConfig::from_pem(
        tls.cert_pem.as_bytes().to_vec(),
        tls.key_pem.as_bytes().to_vec(),
    )
    .await
    .map_err(|e| format!("Failed to build RustlsConfig: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use uuid::Uuid;

    #[test]
    fn generates_and_reloads_ecdsa_p256_cert_with_consistent_fingerprint() {
        let dir = std::env::temp_dir().join(format!("lolremote-tls-test-{}", Uuid::new_v4()));
        let paths = AppPaths::from_data_dir(dir.clone()).unwrap();

        let id1 = load_or_create_tls_identity(&paths).unwrap();
        assert_eq!(id1.fingerprint_sha256.len(), 64);

        let id2 = load_or_create_tls_identity(&paths).unwrap();
        assert_eq!(id1.fingerprint_sha256, id2.fingerprint_sha256);

        let _ = fs::remove_dir_all(dir);
    }
}
