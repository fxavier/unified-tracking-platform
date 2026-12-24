#!/bin/bash
# Deploys a version of UTP to an environment that Terraform has made, or goes back to an earlier one.
#   infrastructure/terraform/deploy.sh staging <commit on main whose CI run is green>
set -euo pipefail
ENVIRONMENT=${1:?Usage: deploy.sh <environment> <commit>}; COMMIT=$(git rev-parse --verify "${2:?Usage: deploy.sh <environment> <commit>}^{commit}")
HERE=$(cd "$(dirname "$0")" && pwd)
outputs=$(terraform -chdir="$HERE/$ENVIRONMENT" output -json deployment)
output() { jq -er ".$1" <<< "$outputs"; }
export AWS_PROFILE=utp-$ENVIRONMENT AWS_DEFAULT_REGION AWS_PAGER=""; AWS_DEFAULT_REGION=$(output region)

certificate=$(output certificate_secret)
if [ "$(aws secretsmanager list-secret-version-ids --secret-id "$certificate" --query 'length(Versions)')" = 0 ]; then
    echo "Making the certificate for trackers"
    WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
    "$HERE/../production/tracker-certificate.sh" "$WORK" "$(output tracker_host)"
    # The authority first: without it no later certificate would be accepted by the trackers.
    cat "$WORK/authority.pem" "$WORK/authority.key" > "$WORK/authority"
    aws secretsmanager put-secret-value --secret-id "$(output authority_secret)" --secret-string "file://$WORK/authority" > /dev/null
    aws secretsmanager put-secret-value --secret-id "$certificate" --secret-string "file://$WORK/tracker.pem" > /dev/null
fi

map=$HERE/../map/mozambique.pmtiles bucket=$(output map_bucket)
if ! aws s3api head-object --bucket "$bucket" --key mozambique.pmtiles > /dev/null 2>&1; then
    [ -f "$map" ] || { echo "Make the map first: docs/runbooks/map.md" >&2; exit 1; }
    echo "Uploading the map"; aws s3 cp --only-show-errors "$map" "s3://$bucket/"
fi

echo "Deploying $COMMIT"
# The files come from the same commit as the images. A new directory each time makes changed files take effect.
commands=$(jq -n --arg commit "$COMMIT" --arg settings "$(output settings)" '{executionTimeout: ["1800"], commands: [
    "set -eu", "cloud-init status --wait > /dev/null || true",
    "directory=/opt/utp/\($commit); rm -rf $directory; mkdir -p $directory",
    "curl -sfL https://codeload.github.com/fxavier/unified-tracking-platform/tar.gz/\($commit) | tar xz --strip-components 1 -C $directory",
    "bash $directory/infrastructure/terraform/on-machine.sh \($settings) \($commit)"]}')
machine=$(output machine)
command=$(aws ssm send-command --instance-ids "$machine" --document-name AWS-RunShellScript --parameters "$commands" --query Command.CommandId --output text)
while sleep 5; do
    result=$(aws ssm get-command-invocation --command-id "$command" --instance-id "$machine" --output json 2> /dev/null) || continue
    case $(jq -r .Status <<< "$result") in Pending | InProgress | Delayed) ;; *) break ;; esac
done
jq -r '.StandardOutputContent, .StandardErrorContent' <<< "$result"
[ "$(jq -r .Status <<< "$result")" = Success ] || { echo "The deployment failed" >&2; exit 1; }
