Throwaway self-signed certificate for the TLS refusal test in src/ipp.rs.

It is not a secret and must not be used anywhere else: it exists so a test can
stand up a real rustls listener on 127.0.0.1, complete a real handshake, and
check that the print refusal names the certificate the handshake actually saw.

Regenerate with:
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes \
    -keyout key.pem -out cert.pem -days 3650 -subj "/CN=127.0.0.1"
  openssl x509 -in cert.pem -outform der -out cert.der
  openssl pkcs8 -topk8 -nocrypt -in key.pem -outform der -out key.der

Then update EXPECTED_FP in src/ipp.rs from:
  openssl x509 -in cert.pem -noout -fingerprint -sha256

Current fingerprint:
  45590db4c9b9362316562cdd06a4734aac360f0aa55b008164d7a39682beca09
