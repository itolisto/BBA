variable "account_id" {
  type        = string
  description = "Twelve-digit id of the dedicated BBA AWS account. Terraform refuses to run against any other account."

  validation {
    condition     = can(regex("^[0-9]{12}$", var.account_id))
    error_message = "account_id must be the 12-digit AWS account id."
  }
}

variable "region" {
  type    = string
  default = "us-east-1"
}

variable "allowed_cidrs" {
  type        = list(string)
  default     = ["0.0.0.0/0"]
  description = "Who may reach the web on port 80. The demo runs on plain HTTP: narrow this to the audience's addresses when you can."
}

variable "instance_type" {
  type        = string
  default     = "t4g.small"
  description = "2 vCPU / 2 GiB Graviton. t4g.micro (1 GiB) is too small for the API, nginx and Mailpit together."
}

variable "db_instance_class" {
  type    = string
  default = "db.t4g.micro"
}

variable "postgres_version" {
  type        = string
  default     = "18.7"
  description = "PostgreSQL 18 or later: the migrations use uuidv7()."
}
