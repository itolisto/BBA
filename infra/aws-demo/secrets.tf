# What the box reads at deploy time. Passwords are SecureString; the rest is plain configuration.
# Nothing is baked into the instance's user data, so a deploy can change any of it.

locals {
  secret_parameters = {
    "db/master_password" = random_password.master.result
    "db/owner_password"  = random_password.owner.result
    "db/app_password"    = random_password.app.result
  }
  config_parameters = {
    "config/region"           = var.region
    "config/rds_host"         = aws_db_instance.main.address
    "config/files_bucket"     = aws_s3_bucket.files.bucket
    "config/artifacts_bucket" = aws_s3_bucket.artifacts.bucket
    "config/public_ip"        = aws_eip.main.public_ip
  }
}

resource "aws_ssm_parameter" "secret" {
  for_each = local.secret_parameters
  name     = "/bba-demo/${each.key}"
  type     = "SecureString"
  value    = each.value
}

resource "aws_ssm_parameter" "config" {
  for_each = local.config_parameters
  name     = "/bba-demo/${each.key}"
  type     = "String"
  value    = each.value
}
