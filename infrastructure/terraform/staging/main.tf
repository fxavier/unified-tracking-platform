terraform {
  required_version = ">= 1.11"
  backend "s3" {
    # The bucket comes from bootstrap.yml: terraform init -backend-config=bucket=<StateBucket>
    key    = "staging.tfstate"
    region = "eu-west-1"
    # The provider's profile below does not apply here.
    profile      = "utp-staging"
    encrypt      = true
    use_lockfile = true
  }
}

# In terraform.tfvars, which stays out of git because the repository is public.
variable "domain" {
  type = string
}

variable "platform_email" {
  type = string
}

variable "alarm_email" {
  type      = string
  sensitive = true
}

variable "region" {
  type    = string
  default = "eu-west-1"
}

provider "aws" {
  region = var.region
  # A profile of this name only, so that a plan can never reach another account by mistake.
  profile = "utp-staging"
  default_tags {
    tags = { project = "utp", environment = "staging" }
  }
}

module "utp" {
  source             = "../utp"
  name               = "staging"
  domain             = var.domain
  platform_email     = var.platform_email
  alarm_email        = var.alarm_email
  machine_type       = "t3a.large"
  database_type      = "db.t4g.micro"
  database_gigabytes = 20
  backup_days        = 7
  keep_data          = false
}

output "name_servers" {
  value = module.utp.name_servers
}

output "address" {
  value = module.utp.address
}

output "deployment" {
  value = module.utp.deployment
}
