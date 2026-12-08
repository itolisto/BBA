output "account_id" {
  value = var.account_id
}

output "region" {
  value = var.region
}

output "public_url" {
  value = "http://${aws_eip.main.public_ip}"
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
