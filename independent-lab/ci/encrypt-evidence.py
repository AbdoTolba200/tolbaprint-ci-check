"""Encrypt evidence with a random AES-256-GCM key wrapped by RSA-OAEP.
The matching PRIVATE key is never part of this repository.
"""
import argparse,base64,json,os,zipfile
from pathlib import Path
from cryptography.hazmat.primitives import hashes,serialization
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
a=argparse.ArgumentParser()
a.add_argument("--source",required=True);a.add_argument("--public",required=True);a.add_argument("--out",required=True)
args=a.parse_args()
out=Path(args.out);out.mkdir(parents=True,exist_ok=True)
root=Path(args.source);root.mkdir(parents=True,exist_ok=True)
tmp=out/"evidence-plain.tmp"
with zipfile.ZipFile(tmp,"w",zipfile.ZIP_DEFLATED) as z:
 for f in root.rglob("*"):
  if f.is_file():z.write(f,f.relative_to(root))
pub=serialization.load_pem_public_key(Path(args.public).read_bytes())
key=AESGCM.generate_key(bit_length=256);nonce=os.urandom(12)
encrypted=AESGCM(key).encrypt(nonce,tmp.read_bytes(),b"independent-lab-evidence-v1")
wrapped=pub.encrypt(key,padding.OAEP(mgf=padding.MGF1(hashes.SHA256()),algorithm=hashes.SHA256(),label=None))
(out/"evidence.zip.enc").write_bytes(encrypted)
(out/"envelope.json").write_text(json.dumps({"version":1,"nonce":base64.b64encode(nonce).decode(),"wrapped_key":base64.b64encode(wrapped).decode(),"algorithm":"RSA-OAEP-SHA256+A256GCM"},indent=2))
tmp.unlink()
