# Checks the plan without an AWS account: terraform init && terraform test
mock_provider "aws" {
  mock_data "aws_availability_zones" {
    defaults = { names = ["a", "b"] }
  }
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{}" }
  }
  override_during = plan
  mock_resource "aws_ses_domain_dkim" {
    defaults = { dkim_tokens = ["a", "b", "c"] }
  }
  mock_resource "aws_db_instance" {
    defaults = { master_user_secret = [{ secret_arn = "arn:aws:secretsmanager:eu-west-1:123456789012:secret:x" }] }
  }
}

variables {
  name               = "test"
  domain             = "utp.example.com"
  platform_email     = "first@example.com"
  machine_type       = "t3a.large"
  database_type      = "db.t4g.micro"
  database_gigabytes = 20
  backup_days        = 14
  keep_data          = true
}

run "only_https_and_trackers_are_open" {
  command = plan
  assert {
    condition     = toset([for rule in aws_vpc_security_group_ingress_rule.machine : rule.from_port]) == toset([443, 5027]) && alltrue([for rule in aws_vpc_security_group_ingress_rule.machine : rule.from_port == rule.to_port])
    error_message = "The machine must accept only 443 and 5027."
  }
  assert {
    condition     = aws_instance.this.metadata_options[0].http_tokens == "required" && aws_instance.this.metadata_options[0].http_put_response_hop_limit == 1
    error_message = "Containers must not be able to use the machine's permissions."
  }
}

run "the_database_is_private_encrypted_and_kept" {
  command = plan
  assert {
    condition     = !aws_db_instance.this.publicly_accessible && aws_vpc_security_group_ingress_rule.database.cidr_ipv4 == null
    error_message = "Only the machine may reach the database."
  }
  assert {
    condition     = aws_db_instance.this.storage_encrypted && aws_instance.this.root_block_device[0].encrypted
    error_message = "Disks must be encrypted."
  }
  assert {
    condition     = aws_db_instance.this.deletion_protection && !aws_db_instance.this.skip_final_snapshot && !aws_s3_bucket.map.force_destroy && aws_db_instance.this.backup_retention_period == 14
    error_message = "Real data must be protected from deletion and backed up."
  }
}

run "the_map_is_private" {
  command = plan
  assert {
    condition     = alltrue([aws_s3_bucket_public_access_block.map.block_public_acls, aws_s3_bucket_public_access_block.map.block_public_policy, aws_s3_bucket_public_access_block.map.ignore_public_acls, aws_s3_bucket_public_access_block.map.restrict_public_buckets])
    error_message = "The bucket must not be public."
  }
}

run "the_list_of_removals_is_private_and_outlives_the_backups" {
  command = plan
  assert {
    condition     = alltrue([aws_s3_bucket_public_access_block.removals.block_public_acls, aws_s3_bucket_public_access_block.removals.block_public_policy, aws_s3_bucket_public_access_block.removals.ignore_public_acls, aws_s3_bucket_public_access_block.removals.restrict_public_buckets])
    error_message = "The bucket must not be public."
  }
  assert {
    condition     = !aws_s3_bucket.removals.force_destroy && one(one(aws_s3_bucket_lifecycle_configuration.removals.rule).expiration).days > aws_db_instance.this.backup_retention_period
    error_message = "What was removed must be known for as long as a backup may still contain it."
  }
}
