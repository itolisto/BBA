# One PostgreSQL 18 instance. RDS creates database "bba" owned by the master user; the box's deploy script then creates the
# bba_owner and bba_app roles with the repository's own db/bootstrap/010-roles.sh (see box-install.sh).
# Passwords are generated here and kept in SSM Parameter Store (secrets.tf); they are also in the local Terraform state,
# which is why the state file is gitignored.

resource "random_password" "master" {
  length  = 24
  special = false
}

resource "random_password" "owner" {
  length  = 24
  special = false
}

resource "random_password" "app" {
  length  = 24
  special = false
}

resource "aws_db_subnet_group" "main" {
  name       = "bba-demo"
  subnet_ids = data.aws_subnets.default.ids
}

resource "aws_db_instance" "main" {
  identifier     = "bba-demo"
  engine         = "postgres"
  engine_version = var.postgres_version
  instance_class = var.db_instance_class

  allocated_storage = 20
  storage_type      = "gp3"
  storage_encrypted = true

  db_name  = "bba"
  username = "bba_master"
  password = random_password.master.result

  db_subnet_group_name   = aws_db_subnet_group.main.name
  vpc_security_group_ids = [aws_security_group.db.id]
  publicly_accessible    = false
  multi_az               = false

  backup_retention_period      = 1
  auto_minor_version_upgrade   = true
  performance_insights_enabled = false

  # A demo database: nothing here is meant to outlive `terraform destroy`.
  skip_final_snapshot = true
  deletion_protection = false
  apply_immediately   = true
}
