#!/usr/bin/env bash

set -euo pipefail

readonly APP_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly GET_CONFIG="/opt/elasticbeanstalk/bin/get-config"
readonly CONFIG_SOURCE="${APP_ROOT}/.platform/alloy/config.alloy"
readonly LOG_CONFIG_SOURCE="${APP_ROOT}/.platform/alloy/logs.alloy"
readonly CONFIG_TARGET="/etc/alloy/config.alloy"
readonly ENV_TARGET="/etc/alloy/grafana-cloud.env"
readonly SYSTEMD_OVERRIDE_DIR="/etc/systemd/system/alloy.service.d"
readonly SYSTEMD_OVERRIDE_FILE="${SYSTEMD_OVERRIDE_DIR}/grafana-cloud.conf"

read_eb_environment() {
  local key="$1"
  local required="${2:-true}"
  local value

  # secret-backed 값도 EB가 hook 환경에 주입한다. get-config는 plain-text 속성만 읽을 수 있다.
  value="${!key:-}"
  if [[ -z "${value}" || "${value}" == "null" ]]; then
    value="$(${GET_CONFIG} environment --key "${key}" 2>/dev/null || true)"
  fi

  if [[ -z "${value}" || "${value}" == "null" ]]; then
    if [[ "${required}" == "true" ]]; then
      echo "Missing required Elastic Beanstalk environment property: ${key}" >&2
      exit 1
    fi
    value=""
  fi

  printf '%s' "${value}"
}

write_systemd_environment() {
  local key="$1"
  local value="$2"

  if [[ "${value}" == *$'\n'* || "${value}" == *$'\r'* || "${value}" == *"'"* ]]; then
    echo "Unsupported character in Elastic Beanstalk environment property: ${key}" >&2
    exit 1
  fi

  printf "%s='%s'\n" "${key}" "${value}"
}

grafana_cloud_url="$(read_eb_environment GRAFANA_CLOUD_PROMETHEUS_URL)"
grafana_cloud_user="$(read_eb_environment GRAFANA_CLOUD_PROMETHEUS_USER)"
grafana_cloud_token="$(read_eb_environment GRAFANA_CLOUD_API_TOKEN)"
grafana_cloud_loki_url="$(read_eb_environment GRAFANA_CLOUD_LOKI_URL false)"
grafana_cloud_loki_user="$(read_eb_environment GRAFANA_CLOUD_LOKI_USER false)"
grafana_cloud_loki_token="$(read_eb_environment GRAFANA_CLOUD_LOKI_API_TOKEN false)"

loki_enabled=false
if [[ -n "${grafana_cloud_loki_url}${grafana_cloud_loki_user}${grafana_cloud_loki_token}" ]]; then
  if [[ -z "${grafana_cloud_loki_url}" || -z "${grafana_cloud_loki_user}" ]]; then
    echo "Set both GRAFANA_CLOUD_LOKI_URL and GRAFANA_CLOUD_LOKI_USER, or leave all Loki properties unset." >&2
    exit 1
  fi
  # 별도 토큰이 없으면 logs:write 권한도 가진 기존 Grafana Cloud 토큰을 사용한다.
  grafana_cloud_loki_token="${grafana_cloud_loki_token:-${grafana_cloud_token}}"
  loki_enabled=true
fi

install -d -o root -g alloy -m 0750 /etc/alloy
install -d -o alloy -g alloy -m 0750 /var/lib/alloy

configuration_file="$(mktemp /etc/alloy/.config.alloy.XXXXXX)"
trap 'rm -f "${configuration_file}" "${environment_file:-}"' EXIT
environment_file="$(mktemp /etc/alloy/.grafana-cloud.env.XXXXXX)"

cat "${CONFIG_SOURCE}" >"${configuration_file}"
if [[ "${loki_enabled}" == "true" ]]; then
  printf '\n' >>"${configuration_file}"
  cat "${LOG_CONFIG_SOURCE}" >>"${configuration_file}"
fi

{
  write_systemd_environment GRAFANA_CLOUD_PROMETHEUS_URL "${grafana_cloud_url}"
  write_systemd_environment GRAFANA_CLOUD_PROMETHEUS_USER "${grafana_cloud_user}"
  write_systemd_environment GRAFANA_CLOUD_API_TOKEN "${grafana_cloud_token}"
  if [[ "${loki_enabled}" == "true" ]]; then
    write_systemd_environment GRAFANA_CLOUD_LOKI_URL "${grafana_cloud_loki_url}"
    write_systemd_environment GRAFANA_CLOUD_LOKI_USER "${grafana_cloud_loki_user}"
    write_systemd_environment GRAFANA_CLOUD_LOKI_API_TOKEN "${grafana_cloud_loki_token}"
  fi
} >"${environment_file}"

# 기존 설정을 교체하기 전에 조합된 설정 전체를 검증한다. 값은 출력하지 않는다.
GRAFANA_CLOUD_PROMETHEUS_URL="${grafana_cloud_url}" \
GRAFANA_CLOUD_PROMETHEUS_USER="${grafana_cloud_user}" \
GRAFANA_CLOUD_API_TOKEN="${grafana_cloud_token}" \
GRAFANA_CLOUD_LOKI_URL="${grafana_cloud_loki_url}" \
GRAFANA_CLOUD_LOKI_USER="${grafana_cloud_loki_user}" \
GRAFANA_CLOUD_LOKI_API_TOKEN="${grafana_cloud_loki_token}" \
  /usr/bin/alloy validate "${configuration_file}"

install -o root -g alloy -m 0640 "${configuration_file}" "${CONFIG_TARGET}"
# systemd가 서비스 시작 전에 읽으므로 Alloy 사용자에게 자격증명 파일 읽기 권한은 주지 않는다.
install -o root -g root -m 0600 "${environment_file}" "${ENV_TARGET}"

install -d -o root -g root -m 0755 "${SYSTEMD_OVERRIDE_DIR}"
cat >"${SYSTEMD_OVERRIDE_FILE}" <<EOF
[Service]
EnvironmentFile=${ENV_TARGET}
EOF
chmod 0644 "${SYSTEMD_OVERRIDE_FILE}"

systemctl daemon-reload
systemctl enable alloy
systemctl restart alloy
systemctl is-active --quiet alloy

echo "Grafana Alloy configured and running (GC logs enabled: ${loki_enabled})."
