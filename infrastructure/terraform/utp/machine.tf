data "aws_ssm_parameter" "ubuntu" {
  name = "/aws/service/canonical/ubuntu/server/24.04/stable/current/amd64/hvm/ebs-gp3/ami-id"
}

resource "aws_instance" "this" {
  ami                    = data.aws_ssm_parameter.ubuntu.insecure_value
  instance_type          = var.machine_type
  subnet_id              = aws_subnet.public.id
  vpc_security_group_ids = [aws_security_group.machine.id]
  iam_instance_profile   = aws_iam_instance_profile.machine.name

  user_data = <<-EOT
    #!/bin/sh
    set -eu
    export DEBIAN_FRONTEND=noninteractive
    # Attaching the Elastic IP changes the machine's address and can cut a download.
    echo 'Acquire::Retries "10";' > /etc/apt/apt.conf.d/80-retries
    apt-get update
    apt-get install -y docker.io docker-compose-v2 jq
    snap install aws-cli --classic
    systemctl enable --now docker
  EOT

  root_block_device {
    volume_type = "gp3"
    volume_size = 40
    encrypted   = true
  }

  metadata_options {
    http_tokens = "required"
    # One step reaches the machine and not its containers, so none of them can use the machine's permissions.
    http_put_response_hop_limit = 1
  }

  tags = { Name = local.name }

  lifecycle {
    # Canonical publishes a new image every few weeks, which must not replace the machine. Ubuntu updates itself.
    ignore_changes = [ami, user_data]
  }
}

resource "aws_eip" "this" {
  domain   = "vpc"
  instance = aws_instance.this.id
  tags     = { Name = local.name }
}

data "aws_iam_policy_document" "machine_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "machine" {
  name               = "${local.name}-machine"
  assume_role_policy = data.aws_iam_policy_document.machine_assume.json
}

resource "aws_iam_instance_profile" "machine" {
  name = "${local.name}-machine"
  role = aws_iam_role.machine.name
}

resource "aws_iam_role_policy_attachment" "session_manager" {
  role       = aws_iam_role.machine.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

data "aws_iam_policy_document" "machine" {
  statement {
    actions = ["secretsmanager:GetSecretValue"]
    # The database administrator's too, because only this machine can reach the database to prepare it.
    resources = [
      aws_secretsmanager_secret.stack.arn,
      aws_secretsmanager_secret.tracker_certificate.arn,
      aws_db_instance.this.master_user_secret[0].secret_arn,
    ]
  }
  statement {
    actions   = ["s3:GetObject"]
    resources = ["${aws_s3_bucket.map.arn}/*"]
  }
  statement {
    actions   = ["s3:ListBucket"]
    resources = [aws_s3_bucket.map.arn, aws_s3_bucket.removals.arn]
  }
  # Not to delete: only the bucket itself forgets.
  statement {
    actions   = ["s3:GetObject", "s3:PutObject"]
    resources = ["${aws_s3_bucket.removals.arn}/*"]
  }
}

resource "aws_iam_role_policy" "machine" {
  name   = "secrets-and-map"
  role   = aws_iam_role.machine.name
  policy = data.aws_iam_policy_document.machine.json
}
