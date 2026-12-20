#!/bin/sh
set -eu

store=healthbridge-local
bucket="$MINIO_MEDICAL_RECORDS_BUCKET"
case "$bucket" in ''|*[!a-z0-9.-]*) exit 2;; esac
: "${MINIO_ACCESS_KEY:?Configure a dedicated MinIO API user}"
: "${MINIO_SECRET_KEY:?Configure a dedicated MinIO API secret}"
test "$MINIO_ACCESS_KEY" != "$MINIO_ROOT_USER"

mc alias set "$store" http://minio:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD" >/dev/null
mc mb --ignore-existing "$store/$bucket" >/dev/null
mc anonymous set none "$store/$bucket" >/dev/null

cat > /tmp/medical-records-policy.json <<EOF
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["s3:GetBucketLocation", "s3:ListBucket", "s3:ListBucketMultipartUploads"],
      "Resource": ["arn:aws:s3:::$bucket"]
    },
    {
      "Effect": "Allow",
      "Action": ["s3:GetObject", "s3:PutObject", "s3:DeleteObject", "s3:AbortMultipartUpload", "s3:ListMultipartUploadParts"],
      "Resource": ["arn:aws:s3:::$bucket/medical/*", "arn:aws:s3:::$bucket/research/*"]
    }
  ]
}
EOF
mc admin policy create "$store" healthbridge-medical /tmp/medical-records-policy.json >/dev/null
if ! mc admin user info "$store" "$MINIO_ACCESS_KEY" >/dev/null 2>&1; then
  mc admin user add "$store" "$MINIO_ACCESS_KEY" "$MINIO_SECRET_KEY" >/dev/null
fi
mc admin policy attach "$store" healthbridge-medical --user "$MINIO_ACCESS_KEY" >/dev/null 2>&1 || true
mc alias set application http://minio:9000 "$MINIO_ACCESS_KEY" "$MINIO_SECRET_KEY" >/dev/null
mc ls "application/$bucket" >/dev/null
