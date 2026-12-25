# One UTP environment (specification §3.1): a machine that runs infrastructure/production, its database, the map and the
# secrets. Staging and production differ only in the variables.
data "aws_region" "current" {}

locals {
  name      = "utp-${var.name}"
  mail_from = "utp@${var.domain}"
}

# What the machine needs to know and is not secret. on-machine.sh reads it.
resource "aws_ssm_parameter" "settings" {
  name = "/${local.name}/settings"
  type = "String"
  value = jsonencode({
    domain             = var.domain
    platform_email     = var.platform_email
    mail_from          = local.mail_from
    smtp_host          = "email-smtp.${data.aws_region.current.region}.amazonaws.com"
    database           = aws_db_instance.this.address
    database_secret    = aws_db_instance.this.master_user_secret[0].secret_arn
    stack_secret       = aws_secretsmanager_secret.stack.arn
    certificate_secret = aws_secretsmanager_secret.tracker_certificate.arn
    map_bucket         = aws_s3_bucket.map.id
    removals_bucket    = aws_s3_bucket.removals.id
    log_group          = aws_cloudwatch_log_group.backend.name
  })
}

data "aws_iam_policy_document" "settings" {
  statement {
    actions   = ["ssm:GetParameter"]
    resources = [aws_ssm_parameter.settings.arn]
  }
}

resource "aws_iam_role_policy" "settings" {
  name   = "settings"
  role   = aws_iam_role.machine.name
  policy = data.aws_iam_policy_document.settings.json
}
