# The staging environment

Staging has the same shape as production: `infrastructure/terraform/utp` describes both, and `infrastructure/terraform/staging`
holds what is particular to staging. It never holds real customers' data.

It costs about 90 US dollars a month without tax and traffic (prices of eu-west-1 on 2026-12-24): the machine
(`t3a.large`) 60, the database (`db.t4g.micro`) 12, disks, address, secrets and domain records about 12, and the alarms up to
6. The two buckets, for the map and for the list of removals, cost about 0.25 together, nearly all of it for looking every
minute whether there is something new to copy. The budget counts tax, so with more than about 10% of it the 100 dollars are
passed. It leaves out credits, such as those of a new account, so it warns about what UTP uses even while AWS charges nothing.

The alarms: nine numbers at 0.30, thirteen alarms at 0.10, the check from outside 1.50, and the log, 0.57 per GB.
Amazon gives the first ten numbers, ten alarms and 5 GB of each month for free, so while nothing else in the account uses
these, they cost about 2.

**Nobody runs `terraform apply` or `terraform destroy`, or changes the bootstrap stack, before the owner has approved the
exact plan.** The files `terraform.tfvars` and `*.tfplan` stay out of git, because the repository is public.

## Once

You need Terraform 1.11 or later, the AWS CLI, `jq`, `openssl`, and Docker to make the map. Do all of it in one checkout of the repository: the settings,
Terraform's working files and the map (`infrastructure/map/mozambique.pmtiles`, see `map.md`) are not in git, and `deploy.sh`
needs the last two.

1. **AWS account:** one used only for UTP, on the paid plan. AWS closes an account on the free plan after six months or when its
   credit is used up, and does not offer everything there. In the account, turn on IAM Identity Center and give yourself access as administrator.
2. **Profile:** `aws configure sso --profile utp-staging`, with region `eu-west-1`. Sign in again with
   `aws sso login --profile utp-staging` when it expires. This leaves no lasting key on the computer.
3. **Budget and state:** the budget comes first, so that a warning exists before anything costs money. The first command
   only makes a change set; show it to the owner, and execute it after approval.

   ```bash
   aws cloudformation deploy --profile utp-staging --stack-name utp-bootstrap --template-file infrastructure/terraform/bootstrap.yml \
     --parameter-overrides AlertEmail=<address> MonthlyLimit=100 --no-execute-changeset
   # It prints the change set's ARN.
   aws cloudformation describe-change-set --profile utp-staging --change-set-name <ARN>
   aws cloudformation execute-change-set --profile utp-staging --change-set-name <ARN>     # after approval
   aws cloudformation wait stack-create-complete --profile utp-staging --stack-name utp-bootstrap   # stack-update-complete for a change
   aws cloudformation describe-stacks --profile utp-staging --stack-name utp-bootstrap --query 'Stacks[0].Outputs'
   ```
4. **Settings:** in `infrastructure/terraform/staging/terraform.tfvars`:

   ```hcl
   domain         = "staging.example.com"
   platform_email = "first.administrator@example.com"
   alarm_email    = "whoever.looks.after.utp@example.com"
   ```
5. **Environment:** in `infrastructure/terraform/staging`:

   ```bash
   terraform init -backend-config=bucket=<StateBucket>
   terraform plan -out staging.tfplan
   terraform apply staging.tfplan     # after approval
   ```
6. **Domain:** enter the `name_servers` that Terraform prints where the domain is registered. For a subdomain, add them there
   as `NS` records of that name. Wait until `dig NS staging.example.com` shows them. HTTPS and email need this.
7. **Alarms:** AWS sends two messages to `alarm_email`, one from Ireland and one from us-east-1. Open the link in both, or no
   alarm arrives. The alarm `backup` is on until the first night's backup, and `silence` and `health` until the first
   deployment.
8. **Email:** a new AWS account may only send to verified addresses. Verify the ones you test with in the SES console, or
   ask there for production access.
9. **Images:** GitHub may create the packages `utp-backend` and `utp-web` as private. Make them public in their settings, or the
   machine cannot download them.
10. **Map:** unless `infrastructure/map/mozambique.pmtiles` is there already, make it as `map.md` says. Protomaps keeps a build for
    about a week only, so if the default one of `extract.sh` is gone, give the date of a current one, and add it to the table in `map.md`.

## Deploy a version, or go back to one

`infrastructure/terraform/deploy.sh staging <commit>`, where the commit is one on `main` whose CI run is green. The first time it
also makes the trackers' certificate, uploads the map (see `map.md`) and prepares the database. It ends by checking what is
reachable and that the database keeps organizations apart.

**After a restore, do not use it, and do not replace the machine,** until Terraform manages the restored database: UTP would go back to
the old one. The script stops if it notices. See "After a restore on AWS" in `restore.md`.

While a new database is prepared, its four passwords are in the arguments of a process on the machine, where anyone with a
shell there can read them.

The SMTP password, unlike the generated ones, is also in Terraform's state, so whoever can read the state bucket can send
email as staging.

If it says that the first start of the machine failed, read `/var/log/cloud-init-output.log` there, and replace the machine
with `terraform plan -replace=module.utp.aws_instance.this -out staging.tfplan`, applied after approval.

Then sign in as `platform_email`. The first password is `UTP_PLATFORM_PASSWORD` in the secret `utp-staging/stack`.

## Look inside

There is no SSH. `aws ssm start-session --profile utp-staging --target <machine>` opens a shell and needs AWS's Session Manager
plugin. The same command with `--document-name AWS-StartPortForwardingSession --parameters portNumber=8090,localPortNumber=8090`
opens Keycloak's console at <http://localhost:8090/auth/admin/>, and with 8092 Traccar's.

## A database that was only partly prepared

The deployment stops and changes nothing. Only while staging has never worked, and after the owner agrees, remove what was
made and deploy again. In a shell on the machine (see "Look inside"):

```bash
sudo -i
export PATH=$PATH:/snap/bin AWS_DEFAULT_REGION=eu-west-1
settings=$(aws ssm get-parameter --name /utp-staging/settings --query Parameter.Value --output text)
export PGPASSWORD=$(aws secretsmanager get-secret-value --secret-id "$(jq -r .database_secret <<< "$settings")" \
  --query SecretString --output text | jq -r .password)
docker run --rm -it -e PGPASSWORD -e PGSSLMODE=verify-full -e PGSSLROOTCERT=/ca.pem -v /etc/utp/database-ca.pem:/ca.pem:ro \
  postgres:18-alpine psql -h "$(jq -r .database <<< "$settings")" -U postgres -d postgres
```

```sql
DROP DATABASE IF EXISTS utp WITH (FORCE);
DROP DATABASE IF EXISTS keycloak WITH (FORCE);
DROP DATABASE IF EXISTS traccar WITH (FORCE);
DROP ROLE IF EXISTS utp_app, utp_owner, keycloak, traccar;
```

## The list of removals

What was removed stays removed after a restore because of the list in `/var/lib/utp/removals` on the machine (ADR-0022). The
machine copies it every minute to the bucket `utp-staging-removals-...`, and `deploy.sh` brings it back, so a new machine has it.
If that fails, the alarm `removals` arrives (`alarms.md`). How to restore: `restore.md`.

## Tracker certificate

`authority.pem`, which goes into every tracker, is the first part of the secret `utp-staging/tracker-authority`. The second part
is its key: only take it out to renew the certificate, which lasts two years. Why and when: "Renewing the tracker
certificate" in `production.md`. In staging, from the repository:

```bash
(
  set -e   # Never go on without the old authority: a new one would be made, and trackers would refuse the certificate.
  work=$(mktemp -d)
  trap 'rm -rf "$work"' EXIT   # Also after a failure, because the authority's key is in there.
  aws secretsmanager get-secret-value --profile utp-staging --secret-id utp-staging/tracker-authority \
    --query SecretString --output text > "$work/authority"
  openssl x509 -in "$work/authority" -out "$work/authority.pem"
  openssl pkey -in "$work/authority" -out "$work/authority.key"
  infrastructure/production/tracker-certificate.sh "$work" trackers.<domain>
  aws secretsmanager put-secret-value --profile utp-staging --secret-id utp-staging/tracker-certificate \
    --secret-string "file://$work/tracker.pem"
  infrastructure/terraform/deploy.sh staging <commit that runs now>
)
```

The deployment brings the new file to the machine, but the proxy reads it only when it starts. In a shell on the machine:
`sudo docker compose -p utp-production restart tracker-tls`.

## Remove everything

`terraform plan -destroy -out staging.tfplan`, then `terraform apply staging.tfplan` after approval. This deletes staging's database without a copy,
the map in its bucket and the list of removals. The state bucket and the budget stay.
