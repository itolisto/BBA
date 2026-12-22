# One Graviton instance runs nginx (the web and the /api proxy), the API (systemd) and Mailpit (the demo's mail catcher).
# The address is an Elastic IP so that the web origin, the S3 CORS rule and the cookies' origin stay fixed.

data "aws_ssm_parameter" "ami" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-arm64"
}

resource "aws_eip" "main" {
  domain = "vpc"
}

resource "aws_instance" "box" {
  ami                         = data.aws_ssm_parameter.ami.value
  instance_type               = var.instance_type
  subnet_id                   = sort(data.aws_subnets.default.ids)[0]
  vpc_security_group_ids      = [aws_security_group.web.id]
  iam_instance_profile        = aws_iam_instance_profile.box.name
  associate_public_ip_address = true

  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required" # IMDSv2 only
    http_put_response_hop_limit = 1
  }

  root_block_device {
    volume_size = 20
    volume_type = "gp3"
    encrypted   = true
  }

  user_data = templatefile("${path.module}/user-data.sh.tftpl", { nginx_conf = chomp(file("${path.module}/nginx.conf")) })

  tags = {
    Name = "bba-demo"
  }

  lifecycle {
    # A newer AMI or an edited first-boot script must not replace a running demo; deploys change the software, not the box.
    ignore_changes = [ami, user_data]
  }
}

resource "aws_eip_association" "box" {
  instance_id   = aws_instance.box.id
  allocation_id = aws_eip.main.id
}
