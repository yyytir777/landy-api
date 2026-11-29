#!/usr/bin/env bash
# Docker 운영 환경에 콘솔/CLI로 직접 고정된 옵션을 저장소의 목표값으로 맞춘다.
# 직접 설정은 .ebextensions보다 우선하므로 03-healthcheck.config / 05-cloudwatch-metrics.config 를 고친 뒤
# 이 스크립트를 실행해야 실제 환경에 반영된다. 상세: docs/DEPLOY.md.
#
# 사용: CloudShell 또는 `aws login` 된 로컬 CLI에서
#   deploy/elasticbeanstalk/apply-pinned-options.sh            # landy-prod
#   EB_ENVIRONMENT_NAME=landy-prod deploy/elasticbeanstalk/apply-pinned-options.sh
set -euo pipefail

script_dir="$(cd "$(dirname "$0")" && pwd)"
options_file="${script_dir}/landy-prod-pinned-options.json"
environment_name="${EB_ENVIRONMENT_NAME:-landy-prod}"
region="${AWS_REGION:-ap-northeast-2}"

python3 -c 'import json,sys; json.load(open(sys.argv[1]))' "$options_file"

read -r status abortable < <(aws elasticbeanstalk describe-environments \
  --region "$region" \
  --environment-names "$environment_name" \
  --no-include-deleted \
  --query 'Environments[0].[Status,AbortableOperationInProgress]' \
  --output text)
if [ "$status" != "Ready" ] || [ "$abortable" != "False" ]; then
  echo "environment is not Ready (status=$status abortable=$abortable); retry after the current operation finishes" >&2
  exit 1
fi

echo "Applying pinned options from $options_file to $environment_name ($region)"
aws elasticbeanstalk update-environment \
  --region "$region" \
  --environment-name "$environment_name" \
  --option-settings "file://${options_file}" \
  --query '[EnvironmentName,Status]' \
  --output text

echo "Waiting for the environment to return to Ready..."
for _ in $(seq 1 60); do
  sleep 10
  status="$(aws elasticbeanstalk describe-environments \
    --region "$region" \
    --environment-names "$environment_name" \
    --no-include-deleted \
    --query 'Environments[0].Status' \
    --output text)"
  echo "  status=$status"
  [ "$status" = "Ready" ] && break
done
[ "$status" = "Ready" ] || { echo "environment did not return to Ready in 10 minutes" >&2; exit 1; }

echo "Effective settings now:"
aws elasticbeanstalk describe-configuration-settings \
  --region "$region" \
  --application-name landy \
  --environment-name "$environment_name" \
  --query "ConfigurationSettings[0].OptionSettings[?Namespace=='aws:elasticbeanstalk:environment:process:default' || (Namespace=='aws:elasticbeanstalk:healthreporting:system' && OptionName=='ConfigDocument')].[OptionName,Value]" \
  --output text
