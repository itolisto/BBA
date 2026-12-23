output "account_id" {
  value = var.account_id
}

output "region" {
  value = var.region
}

# The address people use. scripts/deploy.sh only prints it at the end; its own health check runs on the box, over 127.0.0.1.
output "public_url" {
  value = var.cloudfront_cutover ? "https://${aws_cloudfront_distribution.web.domain_name}" : "http://${aws_eip.main.public_ip}"
}

output "cloudfront_url" {
  value = "https://${aws_cloudfront_distribution.web.domain_name}"
}

output "cloudfront_domain" {
  value = aws_cloudfront_distribution.web.domain_name
}

output "cloudfront_distribution_id" {
  value = aws_cloudfront_distribution.web.id
}

output "public_ip" {
  value = aws_eip.main.public_ip
}

output "instance_id" {
  value = aws_instance.box.id
}

output "rds_endpoint" {
  value = aws_db_instance.main.address
}

output "files_bucket" {
  value = aws_s3_bucket.files.bucket
}

output "artifacts_bucket" {
  value = aws_s3_bucket.artifacts.bucket
}
