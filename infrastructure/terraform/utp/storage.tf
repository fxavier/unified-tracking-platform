resource "aws_s3_bucket" "map" {
  bucket_prefix = "${local.name}-map-"
  force_destroy = !var.keep_data
}

resource "aws_s3_bucket_public_access_block" "map" {
  bucket                  = aws_s3_bucket.map.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "map" {
  bucket = aws_s3_bucket.map.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

# The copy of the list of removals (ADR-0022). It has to survive the machine and the database, which may be lost together.
resource "aws_s3_bucket" "removals" {
  bucket_prefix = "${local.name}-removals-"
  force_destroy = !var.keep_data
}

resource "aws_s3_bucket_public_access_block" "removals" {
  bucket                  = aws_s3_bucket.removals.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "removals" {
  bucket = aws_s3_bucket.removals.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

# Longer than UTP itself needs an entry (21 days), and that is longer than the backups go back.
resource "aws_s3_bucket_lifecycle_configuration" "removals" {
  bucket = aws_s3_bucket.removals.id
  rule {
    id     = "forget"
    status = "Enabled"
    filter {}
    expiration {
      days = 30
    }
  }
}
