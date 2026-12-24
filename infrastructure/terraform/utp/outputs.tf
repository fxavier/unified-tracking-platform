output "name_servers" {
  description = "Enter these where the domain is registered."
  value       = aws_route53_zone.this.name_servers
}

output "address" {
  value = "https://${var.domain}"
}

# What deploy.sh needs.
output "deployment" {
  value = {
    region             = data.aws_region.current.region
    machine            = aws_instance.this.id
    settings           = aws_ssm_parameter.settings.name
    map_bucket         = aws_s3_bucket.map.id
    certificate_secret = aws_secretsmanager_secret.tracker_certificate.arn
    authority_secret   = aws_secretsmanager_secret.tracker_authority.arn
    tracker_host       = "trackers.${var.domain}"
  }
}
