#!/usr/bin/env bash

set -euo pipefail

readonly GRAFANA_REPOSITORY_FILE="/etc/yum.repos.d/grafana.repo"
readonly GRAFANA_GPG_KEY_URL="https://rpm.grafana.com/gpg.key"

if rpm --query alloy >/dev/null 2>&1; then
  echo "Grafana Alloy is already installed."
  exit 0
fi

cat >"${GRAFANA_REPOSITORY_FILE}" <<'EOF'
[grafana]
name=grafana
baseurl=https://rpm.grafana.com
repo_gpgcheck=1
enabled=1
gpgcheck=1
gpgkey=https://rpm.grafana.com/gpg.key
sslverify=1
sslcacert=/etc/pki/tls/certs/ca-bundle.crt
EOF

gpg_key_file="$(mktemp)"
trap 'rm -f "${gpg_key_file}"' EXIT

curl \
  --fail \
  --silent \
  --show-error \
  --location \
  "${GRAFANA_GPG_KEY_URL}" \
  --output "${gpg_key_file}"

rpm --import "${gpg_key_file}"

if command -v dnf >/dev/null 2>&1; then
  dnf install --assumeyes alloy
elif command -v yum >/dev/null 2>&1; then
  yum install --assumeyes alloy
else
  echo "Neither dnf nor yum is available; cannot install Grafana Alloy." >&2
  exit 1
fi

rpm --query alloy >/dev/null
echo "Grafana Alloy installed."
