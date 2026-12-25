# 23: Staging environment with Terraform (TASK-086)

**What to build:** Terraform creates a staging environment on AWS that has the same shape as production, and a release can be deployed to it.

**Needed from the user before starting:** an AWS account and how agents may access it, a domain name, and a monthly budget limit.

**Decided by the user on 2026-12-24:** the user approves every `terraform apply` and `terraform destroy`, for the exact plan shown. Agents never run either without that approval.

**Blocked by:** 22 (Release images and the production stack)

**Status:** needs-info

**Spec:** `specification-1.2.0.md` ADR-018, §3.1 and §9

- [ ] The three open points above are decided and recorded here, without account numbers or keys
- [ ] Terraform state is remote, encrypted and locked, and is never in git
- [x] One set of modules serves staging and production. The region and sizes are variables
- [ ] The environment has one virtual machine, PostgreSQL 18 with PostGIS on RDS with separate databases and users for UTP, Keycloak and Traccar, and two private S3 buckets: for the map and for the list of removals (ADR-0022)
- [x] The database is not reachable from the internet, storage is encrypted, and administration uses no open SSH port
- [ ] The application's database role is not a superuser, owns no table and cannot bypass row-level security. The isolation tests' checks pass against RDS
- [ ] Secrets are in AWS's secret store, and no long-lived AWS key is in GitHub
- [ ] A budget alert exists before the first paid resource
- [ ] A release is deployed to staging with one command, after which sign-in, the live map and a test position work
- [ ] A second `terraform plan` shows no changes

## Comments

2026-12-24: Decided by the user: agents use a new AWS profile, `utp-staging`, and no other; the budget limit is 100 US dollars a month. **Still open: the domain.** The user has none yet, and staging cannot be deployed without one.

2026-12-24: The Terraform code, the deployment command and `docs/runbooks/staging.md` are written. The plan is tested against stand-ins, and the database setup against PostgreSQL with an administrator that is not a superuser. Nothing has run against AWS yet, so every criterion stays open.

2026-12-24: There is no bucket for exports, unlike the criterion above, because exports are stored in the database since ticket 09 and it would stay empty. To be confirmed by the user.

2026-12-24: Ready: the Terraform code, `deploy.sh` and the runbook, with fixes after review. `check-database.sql` now makes the same policy checks as `TenantIsolationTests`, proven on a local PostGIS. The two ticked criteria are shown by the code and `terraform test` alone; there is no production root module yet. Waiting for the AWS account (profile, budget stack, state bucket, apply, checks against RDS, second plan) and for the domain (HTTPS, email, sign-in, live map, test position).

2026-12-25: Decided by the user: there is no bucket for exports, because they are stored in the database. The criterion above is changed accordingly. Still open: the AWS profile and the domain.

2026-12-25: Tickets 36 and 37 are merged and changed this environment: Terraform also needs `alarm_email`, and there is a second bucket, for the list of removals, now named in the criterion above. The estimate is about 90 US dollars a month without tax and traffic, of the limit of 100. The runbook is corrected accordingly. Still open, all from the user: the AWS account on the paid plan with the profile `utp-staging`, the domain, the three values in `terraform.tfvars`, and the approvals.
