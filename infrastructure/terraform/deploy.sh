#!/bin/bash
# Deploys a version of UTP to an environment that Terraform has made, or goes back to an earlier one.
#   infrastructure/terraform/deploy.sh staging <commit on main whose CI run is green>
set -euo pipefail
ENVIRONMENT=${1:?Usage: deploy.sh <environment> <commit>}; COMMIT=$(git rev-parse --verify "${2:?Usage: deploy.sh <environment> <commit>}^{commit}")
HERE=$(cd "$(dirname "$0")" && pwd)
# Before the first command that reaches AWS. Keys in the environment would win over the profile.
export AWS_PROFILE=utp-$ENVIRONMENT AWS_PAGER=""
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN
outputs=$(terraform -chdir="$HERE/$ENVIRONMENT" output -json deployment)
output() { jq -er ".$1" <<< "$outputs"; }
export AWS_DEFAULT_REGION; AWS_DEFAULT_REGION=$(output region)

certificate=$(output certificate_secret)
versions=$(aws secretsmanager list-secret-version-ids --secret-id "$certificate" --query 'length(Versions)')
if [ "$versions" = 0 ]; then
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
    "set -eu",
    # 2 means warnings only.
    "started=0; cloud-init status --wait > /dev/null || started=$?",
    "[ $started = 0 ] || [ $started = 2 ] || { echo The first start of the machine failed, see /var/log/cloud-init-output.log >&2; exit 1; }",
    "directory=/opt/utp/\($commit); rm -rf $directory; mkdir -p $directory",
    "curl -sfL https://codeload.github.com/fxavier/unified-tracking-platform/tar.gz/\($commit) | tar xz --strip-components 1 -C $directory",
    "bash $directory/infrastructure/terraform/on-machine.sh \($settings) \($commit)"]}')
machine=$(output machine)
command=$(aws ssm send-command --instance-ids "$machine" --document-name AWS-RunShellScript --timeout-seconds 300 --parameters "$commands" --query Command.CommandId --output text)
attempts=0
while sleep 5; do
    if result=$(aws ssm get-command-invocation --command-id "$command" --instance-id "$machine" --output json 2>&1); then
        case $(jq -r .Status <<< "$result") in Pending | InProgress | Delayed) ;; *) break ;; esac
    fi
    # 35 minutes: longer than the command may take to arrive (5) and to run (30). An expired session would otherwise be asked for ever.
    [ $((attempts += 1)) -lt 420 ] || { printf 'Gave up waiting for command %s. The last answer:\n%s\n' "$command" "$result" >&2; exit 1; }
done
jq -r '.StandardOutputContent, .StandardErrorContent' <<< "$result"
[ "$(jq -r .Status <<< "$result")" = Success ] || { echo "The deployment failed" >&2; exit 1; }
