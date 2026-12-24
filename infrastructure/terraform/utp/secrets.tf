locals {
  generated = toset([
    "UTP_DB_OWNER_PASSWORD", "UTP_DB_APP_PASSWORD", "UTP_KEYCLOAK_DB_PASSWORD", "UTP_TRACCAR_DB_PASSWORD",
    "UTP_KEYCLOAK_CLIENT_SECRET", "UTP_TRACCAR_SECRET", "UTP_TRACCAR_TOKEN",
    "UTP_KEYCLOAK_ADMIN_PASSWORD", "UTP_PLATFORM_PASSWORD",
  ])
}

# Made anew in every run and never written to the state. They are stored only when the version below changes.
ephemeral "random_password" "stack" {
  for_each = local.generated
  length   = 40
  special  = false
}

resource "aws_secretsmanager_secret" "stack" {
  name                    = "${local.name}/stack"
  description             = "The secrets of infrastructure/production/example.env"
  recovery_window_in_days = var.keep_data ? 30 : 0
}

resource "aws_secretsmanager_secret_version" "stack" {
  secret_id = aws_secretsmanager_secret.stack.id
  secret_string_wo = jsonencode(merge(
    { for name, password in ephemeral.random_password.stack : name => password.result },
    { UTP_SMTP_USERNAME = aws_iam_access_key.mail.id, UTP_SMTP_PASSWORD = aws_iam_access_key.mail.ses_smtp_password_v4 },
  ))
  # Raising this replaces every secret, and the databases and Keycloak would still have the old ones.
  secret_string_wo_version = 1
}

# deploy.sh fills these two. The authority signs new certificates and is in every tracker, so the machine cannot read it.
resource "aws_secretsmanager_secret" "tracker_certificate" {
  name                    = "${local.name}/tracker-certificate"
  recovery_window_in_days = var.keep_data ? 30 : 0
}

resource "aws_secretsmanager_secret" "tracker_authority" {
  name                    = "${local.name}/tracker-authority"
  recovery_window_in_days = var.keep_data ? 30 : 0
}
