#!/bin/sh
# Makes the certificate that trackers check. The first run also makes the authority that goes into every tracker; later
# runs renew the certificate and keep the authority, so that trackers need no change.
#   infrastructure/production/tracker-certificate.sh <directory outside the repository> <host name trackers connect to>
set -eu
umask 077
DIRECTORY=${1:?Usage: tracker-certificate.sh <directory> <host name>}; HOST=${2:?Usage: tracker-certificate.sh <directory> <host name>}
mkdir -p "$DIRECTORY"; cd "$DIRECTORY"
if [ ! -f authority.key ]; then
    openssl req -x509 -newkey rsa:2048 -nodes -days 7300 -subj "/CN=UTP trackers" -keyout authority.key -out authority.pem \
        -addext "keyUsage=critical,keyCertSign,cRLSign" 2> /dev/null
fi
openssl req -newkey rsa:2048 -nodes -subj "/CN=$HOST" -keyout new.key -out new.csr 2> /dev/null
printf 'subjectAltName=DNS:%s\nbasicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\nsubjectKeyIdentifier=hash\nauthorityKeyIdentifier=keyid\n' "$HOST" > new.ext
openssl x509 -req -in new.csr -CA authority.pem -CAkey authority.key -CAcreateserial -days 730 -extfile new.ext -out new.crt 2> /dev/null
cat new.crt new.key > tracker.pem
rm new.key new.csr new.ext new.crt
openssl x509 -in tracker.pem -noout -subject -enddate
echo "Put authority.pem into the trackers. Keep authority.key somewhere safe, away from the server."
