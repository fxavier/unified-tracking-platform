resource "aws_db_subnet_group" "this" {
  name       = local.name
  subnet_ids = aws_subnet.database[*].id
}

# The databases and their users for UTP, Keycloak and Traccar come from infrastructure/production/database.sql.
resource "aws_db_instance" "this" {
  identifier     = local.name
  engine         = "postgres"
  engine_version = "18"
  instance_class = var.database_type

  storage_type      = "gp3"
  allocated_storage = var.database_gigabytes
  storage_encrypted = true

  # RDS makes the administrator's password and keeps it in the secret store, so Terraform never sees it.
  username                    = "postgres"
  manage_master_user_password = true

  db_subnet_group_name   = aws_db_subnet_group.this.name
  vpc_security_group_ids = [aws_security_group.database.id]
  publicly_accessible    = false
  multi_az               = false

  # Any moment within these days can be restored.
  backup_retention_period = var.backup_days
  backup_window           = "00:30-01:00"
  maintenance_window      = "sun:01:30-sun:02:30"
  copy_tags_to_snapshot   = true

  deletion_protection       = var.keep_data
  skip_final_snapshot       = !var.keep_data
  final_snapshot_identifier = var.keep_data ? "${local.name}-final" : null
}
