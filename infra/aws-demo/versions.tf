# BBA CORE demo environment on AWS (ADR-0022): one EC2 instance (API + web) and one RDS instance.
# Everything here goes through the AWS CLI profile "bba" of the dedicated BBA account. The default profile of this machine
# belongs to another project's account and is never used.

terraform {
  required_version = ">= 1.6"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.6"
    }
  }
}

provider "aws" {
  region  = var.region
  profile = "bba"

  # Fails hard against any other account, whatever the profile points to.
  allowed_account_ids = [var.account_id]

  default_tags {
    tags = {
      Project   = "bba-demo"
      ManagedBy = "terraform"
    }
  }
}
