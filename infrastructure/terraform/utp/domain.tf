# Wherever the domain is registered, its name servers have to point here. The output "name_servers" lists them.
resource "aws_route53_zone" "this" {
  name          = var.domain
  force_destroy = !var.keep_data
}

resource "aws_route53_record" "machine" {
  for_each = toset([var.domain, "trackers.${var.domain}"])
  zone_id  = aws_route53_zone.this.zone_id
  name     = each.key
  type     = "A"
  ttl      = 300
  records  = [aws_eip.this.public_ip]
}

resource "aws_ses_domain_identity" "this" {
  domain = var.domain
}

# These records also prove to SES that the domain is ours.
resource "aws_ses_domain_dkim" "this" {
  domain = aws_ses_domain_identity.this.domain
}

resource "aws_route53_record" "mail_signature" {
  count   = 3
  zone_id = aws_route53_zone.this.zone_id
  name    = "${aws_ses_domain_dkim.this.dkim_tokens[count.index]}._domainkey.${var.domain}"
  type    = "CNAME"
  ttl     = 300
  records = ["${aws_ses_domain_dkim.this.dkim_tokens[count.index]}.dkim.amazonses.com"]
}

resource "aws_route53_record" "mail_policy" {
  zone_id = aws_route53_zone.this.zone_id
  name    = "_dmarc.${var.domain}"
  type    = "TXT"
  ttl     = 300
  records = ["v=DMARC1; p=reject"]
}

# SMTP has no other way to sign in than a key. It can only send email from this domain, and it lives in the secret store
# and in the encrypted state.
resource "aws_iam_user" "mail" {
  name = "${local.name}-mail"
}

data "aws_iam_policy_document" "mail" {
  statement {
    actions   = ["ses:SendRawEmail"]
    resources = ["*"]
    condition {
      test     = "StringEquals"
      variable = "ses:FromAddress"
      values   = [local.mail_from]
    }
  }
}

resource "aws_iam_user_policy" "mail" {
  name   = "send"
  user   = aws_iam_user.mail.name
  policy = data.aws_iam_policy_document.mail.json
}

resource "aws_iam_access_key" "mail" {
  user = aws_iam_user.mail.name
}
