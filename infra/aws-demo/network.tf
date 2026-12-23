# The account's default VPC: a demo needs no network of its own. The database is not publicly reachable;
# the instance has no SSH port (shell and port forwarding go through SSM Session Manager).

data "aws_vpc" "default" {
  default = true
}

data "aws_subnets" "default" {
  filter {
    name   = "vpc-id"
    values = [data.aws_vpc.default.id]
  }
  filter {
    name   = "default-for-az"
    values = ["true"]
  }
}

# CloudFront's addresses that fetch from an origin (ADR-0022, amendment 1). The list counts as its maximum number of entries
# against the security group's rule quota, so check the quota before the cutover (README, "Stage 2 checklist").
data "aws_ec2_managed_prefix_list" "cloudfront" {
  name = "com.amazonaws.global.cloudfront.origin-facing"
}

resource "aws_security_group" "web" {
  name        = "bba-demo-web"
  description = "BBA demo: HTTP in, everything out"
  vpc_id      = data.aws_vpc.default.id
}

# Trial phase: the IP is open to allowed_cidrs. After the cutover these rules are gone and only CloudFront reaches port 80.
resource "aws_vpc_security_group_ingress_rule" "web_http" {
  for_each          = var.cloudfront_cutover ? toset([]) : toset(var.allowed_cidrs)
  security_group_id = aws_security_group.web.id
  cidr_ipv4         = each.value
  from_port         = 80
  to_port           = 80
  ip_protocol       = "tcp"
  description       = "HTTP"
}

resource "aws_vpc_security_group_ingress_rule" "web_http_cloudfront" {
  count             = var.cloudfront_cutover ? 1 : 0
  security_group_id = aws_security_group.web.id
  prefix_list_id    = data.aws_ec2_managed_prefix_list.cloudfront.id
  from_port         = 80
  to_port           = 80
  ip_protocol       = "tcp"
  description       = "HTTP from CloudFront only"
}

resource "aws_vpc_security_group_egress_rule" "web_all" {
  security_group_id = aws_security_group.web.id
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "-1"
  description       = "Packages, container images, S3, SSM, RDS"
}

resource "aws_security_group" "db" {
  name        = "bba-demo-db"
  description = "BBA demo: PostgreSQL from the web instance only"
  vpc_id      = data.aws_vpc.default.id
}

resource "aws_vpc_security_group_ingress_rule" "db_from_web" {
  security_group_id            = aws_security_group.db.id
  referenced_security_group_id = aws_security_group.web.id
  from_port                    = 5432
  to_port                      = 5432
  ip_protocol                  = "tcp"
  description                  = "PostgreSQL from the instance"
}
