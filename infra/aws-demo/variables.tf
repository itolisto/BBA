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
  description = "Who may reach the box on port 80 while cloudfront_cutover is false (the trial phase: the IP and CloudFront both serve the app). Ignored after the cutover, when only CloudFront's origin-facing addresses may."
}

variable "cloudfront_cutover" {
  type        = bool
  default     = true
  description = <<-EOT
    false (the trial phase): the box still answers on its IP (allowed_cidrs), and the API trusts both origins, http://<ip> and the CloudFront URL.
    true (the cutover): port 80 of the box opens only to CloudFront's origin-facing prefix list, nginx refuses (403) any request without the
    X-Origin-Verify secret, the API's cookies become Secure and the API trusts only the CloudFront URL. Changing it needs a full release
    (scripts/deploy.sh --full); a web-only release stops when this value differs from what the API was configured with.
    Default true since the cutover of 2026-12-23, so an apply that forgets it never reopens the IP; only an explicit
    -var cloudfront_cutover=false (the rollback) does.
  EOT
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
