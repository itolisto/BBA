# HTTPS for the demo (ADR-0022, amendment 1): one CloudFront distribution in front of the box, on its default
# *.cloudfront.net certificate (no domain, no ACM). The viewer's leg is HTTPS; the leg from CloudFront to the box stays plain
# HTTP over the internet, so the box accepts it only from CloudFront (the origin-facing prefix list in network.tf) and only with
# a secret header (X-Origin-Verify) that nginx checks (nginx.conf). Until variables.tf's cloudfront_cutover is true the box
# also still answers on its IP, and nginx only records whether the secret arrived.

# What each path is cached as: the API and the pages never (a cached index.html on a deep route would name chunks a deploy has
# removed); the hashed script and style files, yes (nginx.conf gives them a year, immutable).
data "aws_cloudfront_cache_policy" "disabled" {
  name = "Managed-CachingDisabled"
}

data "aws_cloudfront_cache_policy" "optimized" {
  name = "Managed-CachingOptimized"
}

# Every cookie, query string and header of the viewer except Host (the box answers to any host name).
data "aws_cloudfront_origin_request_policy" "all_viewer" {
  name = "Managed-AllViewerExceptHostHeader"
}

resource "random_password" "origin_verify" {
  length  = 40
  special = false
  upper   = false # nginx compares it without regard to case
}

resource "aws_cloudfront_distribution" "web" {
  enabled = true
  comment = "BBA demo: HTTPS in front of the box (ADR-0022)"
  # IPv4 only: the sign-in lock counts per address (BR-AUTH-003), and an IPv6 viewer could rotate through its /64 to dodge it.
  is_ipv6_enabled = false
  http_version    = "http2and3"
  price_class     = "PriceClass_100"

  origin {
    origin_id   = "box"
    domain_name = aws_eip.main.public_dns

    custom_origin_config {
      http_port                = 80
      https_port               = 443
      origin_protocol_policy   = "http-only"
      origin_ssl_protocols     = ["TLSv1.2"]
      origin_read_timeout      = 60 # longer may need a quota increase (AWS sources differ); nginx's own read timeout is 120 s
      origin_keepalive_timeout = 5
    }

    custom_header {
      name  = "X-Origin-Verify"
      value = random_password.origin_verify.result
    }
  }

  # Everything not matched below (the pages, /i18n, fonts): never cached.
  default_cache_behavior {
    target_origin_id         = "box"
    viewer_protocol_policy   = "redirect-to-https"
    allowed_methods          = ["GET", "HEAD", "OPTIONS"]
    cached_methods           = ["GET", "HEAD"]
    compress                 = true
    cache_policy_id          = data.aws_cloudfront_cache_policy.disabled.id
    origin_request_policy_id = data.aws_cloudfront_origin_request_policy.all_viewer.id
  }

  # Order matters: /api/* first, so that an API path ending in .js or .css is never cached.
  ordered_cache_behavior {
    path_pattern             = "/api/*"
    target_origin_id         = "box"
    viewer_protocol_policy   = "redirect-to-https"
    allowed_methods          = ["GET", "HEAD", "OPTIONS", "PUT", "POST", "PATCH", "DELETE"]
    cached_methods           = ["GET", "HEAD"]
    compress                 = true
    cache_policy_id          = data.aws_cloudfront_cache_policy.disabled.id
    origin_request_policy_id = data.aws_cloudfront_origin_request_policy.all_viewer.id
  }

  ordered_cache_behavior {
    path_pattern           = "*.js"
    target_origin_id       = "box"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD", "OPTIONS"]
    cached_methods         = ["GET", "HEAD"]
    compress               = true
    cache_policy_id        = data.aws_cloudfront_cache_policy.optimized.id
  }

  ordered_cache_behavior {
    path_pattern           = "*.css"
    target_origin_id       = "box"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD", "OPTIONS"]
    cached_methods         = ["GET", "HEAD"]
    compress               = true
    cache_policy_id        = data.aws_cloudfront_cache_policy.optimized.id
  }

  # No custom error responses: they would rewrite the API's own 403 and 404.

  restrictions {
    geo_restriction {
      restriction_type = "none"
    }
  }

  viewer_certificate {
    cloudfront_default_certificate = true
  }

  # The origin's name resolves only once the address is on the box.
  depends_on = [aws_eip_association.box]
}
