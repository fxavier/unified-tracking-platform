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
  mock_resource "aws_sns_topic" {
    defaults = { arn = "arn:aws:sns:eu-west-1:123456789012:alarms" }
  }
  mock_resource "aws_db_instance" {
    defaults = { master_user_secret = [{ secret_arn = "arn:aws:secretsmanager:eu-west-1:123456789012:secret:x" }] }
  }
}

variables {
  name               = "test"
  domain             = "utp.example.com"
  platform_email     = "first@example.com"
  alarm_email        = "alarms@example.com"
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

run "someone_is_told_about_every_alarm" {
  command = plan
  assert {
    condition = toset(concat([for alarm in aws_cloudwatch_metric_alarm.reported : alarm.metric_name], [for alarm in [
      aws_cloudwatch_metric_alarm.silence, aws_cloudwatch_metric_alarm.health, aws_cloudwatch_metric_alarm.backup, aws_cloudwatch_metric_alarm.database_disk,
      ] : alarm.metric_name])) == toset([
      "noPositions", "missingPositions", "quarantine", "stuckEvents", "retentionMissed", "alertEmailsUnsent", "removalsUnsafe", "certificateExpiring", "diskFreePercent",
      "HealthCheckStatus", "MatchedEvents", "FreeStorageSpace",
    ])
    error_message = "An alarm is missing."
  }
  assert {
    condition = alltrue([for alarm in concat(values(aws_cloudwatch_metric_alarm.reported), [
      aws_cloudwatch_metric_alarm.silence, aws_cloudwatch_metric_alarm.health, aws_cloudwatch_metric_alarm.backup, aws_cloudwatch_metric_alarm.database_disk,
      ]) : length(alarm.alarm_actions) == 1 && length(alarm.ok_actions) == 1
    && strcontains(alarm.alarm_description, "/docs/runbooks/alarms.md#${trimprefix(alarm.alarm_name, "utp-test-")}")])
    error_message = "Each alarm must say when it starts and ends, and link to its section of the runbook."
  }
  assert {
    condition     = length(aws_sns_topic_subscription.alarms) == 2 && alltrue([for subscription in aws_sns_topic_subscription.alarms : subscription.endpoint == "alarms@example.com"])
    error_message = "Alarms must reach the address."
  }
}

run "silence_is_an_alarm_too" {
  command = plan
  assert {
    condition = alltrue([for alarm in [
      aws_cloudwatch_metric_alarm.silence, aws_cloudwatch_metric_alarm.health, aws_cloudwatch_metric_alarm.backup,
    ] : alarm.treat_missing_data == "breaching"])
    error_message = "No reports, no health check and no backup must raise an alarm."
  }
}

run "the_health_check_runs_outside" {
  command = plan
  assert {
    condition     = aws_route53_health_check.this.fqdn == "utp.example.com" && aws_route53_health_check.this.type == "HTTPS" && aws_cloudwatch_metric_alarm.health.region == "us-east-1" && aws_sns_topic.alarms["health"].region == "us-east-1"
    error_message = "Amazon must check the public address, and it reports that only in us-east-1."
  }
}

run "logs_are_kept_for_a_limited_time" {
  command = plan
  assert {
    condition     = aws_cloudwatch_log_group.backend.retention_in_days == 30
    error_message = "Logs must not be kept for ever."
  }
}
