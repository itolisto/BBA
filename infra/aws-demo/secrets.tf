# What the box reads at deploy time. Passwords are SecureString; the rest is plain configuration.
# Nothing is baked into the instance's user data, so a deploy can change any of it.

locals {
  secret_parameters = {
    "db/master_password" = random_password.master.result
    "db/owner_password"  = random_password.owner.result
    "db/app_password"    = random_password.app.result
    # The value CloudFront sends in X-Origin-Verify; nginx on the box reads it to tell CloudFront's requests from anyone else's.
    "cloudfront/origin_secret" = random_password.origin_verify.result
  }
  config_parameters = {
    "config/region"           = var.region
    "config/rds_host"         = aws_db_instance.main.address
    "config/files_bucket"     = aws_s3_bucket.files.bucket
    "config/artifacts_bucket" = aws_s3_bucket.artifacts.bucket
    "config/public_ip"        = aws_eip.main.public_ip
    # The HTTPS origin of the web and whether the box serves only through it (variables.tf, cloudfront_cutover).
    "config/web_origin"         = "https://${aws_cloudfront_distribution.web.domain_name}"
    "config/cloudfront_cutover" = tostring(var.cloudfront_cutover)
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
