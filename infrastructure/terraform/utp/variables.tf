variable "name" {
  description = "The environment, for example staging. Part of every name."
  type        = string
}

variable "domain" {
  description = "Where people open UTP. Trackers connect to trackers.<domain>."
  type        = string
}

variable "platform_email" {
  description = "UTP's first platform administrator."
  type        = string
}

variable "alarm_email" {
  description = "Told about every alarm. Kept out of what Terraform prints, and out of the repository."
  type        = string
  sensitive   = true
}

variable "machine_type" {
  description = "Must be x86, like the images. The whole stack needs more than 4 GB."
  type        = string
}

variable "database_type" {
  type = string
}

variable "database_gigabytes" {
  type = number
}

variable "backup_days" {
  type = number
}

variable "keep_data" {
  description = "Refuses to delete the database and the map. True wherever there is real data."
  type        = bool
}
