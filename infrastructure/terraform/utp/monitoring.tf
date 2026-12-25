# Who is told when something is wrong. The backend writes one line with numbers every five minutes (Monitoring.java), and
# most alarms are made from it. docs/runbooks/alarms.md has a section for each alarm.
resource "aws_cloudwatch_log_group" "backend" {
  name              = "/${local.name}/backend"
  retention_in_days = 30
}

data "aws_iam_policy_document" "logs" {
  statement {
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${aws_cloudwatch_log_group.backend.arn}:*"]
  }
}

# Docker itself sends the logs, with the machine's permissions. The containers still have none.
resource "aws_iam_role_policy" "logs" {
  name   = "logs"
  role   = aws_iam_role.machine.name
  policy = data.aws_iam_policy_document.logs.json
}

# Amazon measures its health checks from outside only in us-east-1, and an alarm can only tell a topic in its own region.
resource "aws_sns_topic" "alarms" {
  for_each = { main = data.aws_region.current.region, health = "us-east-1" }
  region   = each.value
  name     = "${local.name}-alarms"
}

# AWS sends a message to the address for each of the two, and tells it nothing before both are confirmed.
resource "aws_sns_topic_subscription" "alarms" {
  for_each  = aws_sns_topic.alarms
  region    = each.value.region
  topic_arn = each.value.arn
  protocol  = "email"
  endpoint  = var.alarm_email
}

locals {
  runbook = "https://github.com/fxavier/unified-tracking-platform/blob/main/docs/runbooks/alarms.md"
  # By the name of the section in alarms.md: the number in the backend's line, and what it must not reach.
  reported = {
    no-positions        = { number = "noPositions", what = "No tracker has reported for 15 minutes" }
    missing-positions   = { number = "missingPositions", what = "Traccar does not forward more than 1% of the positions" }
    quarantine          = { number = "quarantine", what = "More than 1% of the positions cannot be used" }
    stuck-events        = { number = "stuckEvents", what = "Events have waited for more than 10 minutes, so alerts are missing" }
    retention-missed    = { number = "retentionMissed", what = "Expired data was not deleted last night" }
    alert-emails-unsent = { number = "alertEmailsUnsent", what = "Emails about alerts cannot be delivered" }
    removals            = { number = "removalsUnsafe", what = "What is removed would come back after a restore" }
    certificate         = { number = "certificateExpiring", what = "A certificate expires soon or cannot be read" }
    disk                = { number = "diskFreePercent", what = "The machine's disk is almost full", below = 15 }
  }
}

resource "aws_cloudwatch_log_metric_filter" "reported" {
  for_each       = local.reported
  name           = "${local.name}-${each.key}"
  log_group_name = aws_cloudwatch_log_group.backend.name
  pattern        = "{ $.logger_name = \"com.utp.Monitoring\" && $.${each.value.number} = * }"
  metric_transformation {
    namespace = local.name
    name      = each.value.number
    value     = "$.${each.value.number}"
  }
}

# Twice in a row, so that a restart, which leaves work waiting for a moment, tells nobody.
resource "aws_cloudwatch_metric_alarm" "reported" {
  for_each            = local.reported
  alarm_name          = "${local.name}-${each.key}"
  alarm_description   = "${each.value.what}. ${local.runbook}#${each.key}"
  namespace           = local.name
  metric_name         = aws_cloudwatch_log_metric_filter.reported[each.key].metric_transformation[0].name
  statistic           = can(each.value.below) ? "Minimum" : "Maximum"
  comparison_operator = can(each.value.below) ? "LessThanThreshold" : "GreaterThanThreshold"
  threshold           = try(each.value.below, 0)
  period              = 300
  evaluation_periods  = 2
  # The next alarm is for silence. Neither starts nor ends this one.
  treat_missing_data = "ignore"
  alarm_actions      = [aws_sns_topic.alarms["main"].arn]
  ok_actions         = [aws_sns_topic.alarms["main"].arn]
}

resource "aws_cloudwatch_metric_alarm" "silence" {
  alarm_name          = "${local.name}-silence"
  alarm_description   = "UTP has stopped reporting how it is, so no other alarm can be trusted. ${local.runbook}#silence"
  namespace           = local.name
  metric_name         = aws_cloudwatch_log_metric_filter.reported["no-positions"].metric_transformation[0].name
  statistic           = "SampleCount"
  comparison_operator = "LessThanThreshold"
  threshold           = 1
  period              = 300
  evaluation_periods  = 3
  treat_missing_data  = "breaching"
  alarm_actions       = [aws_sns_topic.alarms["main"].arn]
  ok_actions          = [aws_sns_topic.alarms["main"].arn]
}

# RDS announces only a backup that has finished, so this waits for that. One is made every night (database.tf).
resource "aws_cloudwatch_event_rule" "backup" {
  name        = "${local.name}-backup"
  description = "Counts the finished backups of the database"
  event_pattern = jsonencode({
    source      = ["aws.rds"]
    detail-type = ["RDS DB Instance Event"]
    resources   = [aws_db_instance.this.arn]
    detail      = { EventID = ["RDS-EVENT-0002"] }
  })
}

resource "aws_cloudwatch_metric_alarm" "backup" {
  alarm_name          = "${local.name}-backup"
  alarm_description   = "The database has had no backup for 26 hours. ${local.runbook}#backup"
  namespace           = "AWS/Events"
  metric_name         = "MatchedEvents"
  dimensions          = { RuleName = aws_cloudwatch_event_rule.backup.name }
  statistic           = "Sum"
  comparison_operator = "LessThanThreshold"
  threshold           = 1
  period              = 3600
  evaluation_periods  = 26
  treat_missing_data  = "breaching"
  alarm_actions       = [aws_sns_topic.alarms["main"].arn]
  ok_actions          = [aws_sns_topic.alarms["main"].arn]
}

resource "aws_cloudwatch_metric_alarm" "database_disk" {
  alarm_name          = "${local.name}-database-disk"
  alarm_description   = "The database's disk is almost full. ${local.runbook}#database-disk"
  namespace           = "AWS/RDS"
  metric_name         = "FreeStorageSpace"
  dimensions          = { DBInstanceIdentifier = aws_db_instance.this.identifier }
  statistic           = "Minimum"
  comparison_operator = "LessThanThreshold"
  threshold           = var.database_gigabytes * pow(1024, 3) * 0.15
  period              = 300
  evaluation_periods  = 3
  treat_missing_data  = "ignore"
  alarm_actions       = [aws_sns_topic.alarms["main"].arn]
  ok_actions          = [aws_sns_topic.alarms["main"].arn]
}

# From Amazon's own places around the world, as people reach UTP. It answers only if the backend and the database do.
resource "aws_route53_health_check" "this" {
  type              = "HTTPS"
  fqdn              = var.domain
  port              = 443
  resource_path     = "/actuator/health"
  request_interval  = 30
  failure_threshold = 3
  tags              = { Name = local.name }
}

resource "aws_cloudwatch_metric_alarm" "health" {
  region              = "us-east-1"
  alarm_name          = "${local.name}-health"
  alarm_description   = "UTP cannot be reached from outside. ${local.runbook}#health"
  namespace           = "AWS/Route53"
  metric_name         = "HealthCheckStatus"
  dimensions          = { HealthCheckId = aws_route53_health_check.this.id }
  statistic           = "Minimum"
  comparison_operator = "LessThanThreshold"
  threshold           = 1
  period              = 60
  evaluation_periods  = 3
  treat_missing_data  = "breaching"
  alarm_actions       = [aws_sns_topic.alarms["health"].arn]
  ok_actions          = [aws_sns_topic.alarms["health"].arn]
}
