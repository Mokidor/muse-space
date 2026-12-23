"""Run only on the original release machine. No upload or installation."""
from pathlib import Path
from hashlib import sha256
import os, subprocess, re, argparse, tempfile, shutil, zipfile

CERT="2e284650665fbbbc8ec8d35838b3ce30f35a8eba57e9720cae78285e55f38efa"
OLD="88c2322acd95737cb21be1da38a478570ca2e76c2e14af00f0e017c8bbbf4fce"
def check(ok, why):
    if not ok: raise SystemExit(why)

def digest(file):
    return sha256(file.read_bytes()).hexdigest()

def main():
    cli=argparse.ArgumentParser()
    cli.add_argument("original",type=Path)
    cli.add_argument("candidate",type=Path)
    cli.add_argument("output",type=Path)
    cli.add_argument("--sha256",required=True,help="Reviewed unsigned APK digest")
    cli.add_argument("--check-only",action="store_true",help="Check original and candidate without signing")
    opt=cli.parse_args()
    sdk=Path(os.environ['ANDROID_HOME'])/'build-tools'/'35.0.0'
    def tool(name):
        suffix=('.bat' if name=='apksigner' else '.exe') if os.name=='nt' else ''
        return str(sdk/(name+suffix))
    def read(*args):
        return subprocess.check_output(args).decode(errors='replace')
    def identity(apk, version, number):
        text=read(tool('aapt'),'dump','badging',str(apk))
        check(f"package: name='com.local.musespace' versionCode='{number}' versionName='{version}'" in text,
              "Wrong package or version")
        check('application-debuggable' not in text and "native-code: 'arm64-v8a'" in text
              and 'top.niunaijun.blackboxa.view.main.WelcomeActivity' in text, "Unexpected build")
    def verify(apk):
        info=read(tool('apksigner'),'verify','--print-certs',str(apk))
        check(re.findall(r'Signer #\d+ certificate SHA-256 digest: (\w+)',info)==[CERT],"Signer mismatch")
    check(digest(opt.original)==OLD,"Wrong reference APK")
    identity(opt.original,'1.1.8',419)
    verify(opt.original)
    check(digest(opt.candidate)==opt.sha256.lower(),"Unsigned digest mismatch")
    identity(opt.candidate,'1.3.25',455)
    subprocess.run([tool('zipalign'),'-c','-P','16','4',str(opt.candidate)],check=True)
    with zipfile.ZipFile(opt.candidate) as apk:
        check(apk.testzip() is None and not any(re.match(r'META-INF/[^/]+\.(RSA|DSA|EC|SF)$',n,re.I)
                 for n in apk.namelist()) and b'APK Sig Block 42' not in opt.candidate.read_bytes(),
              "Not a clean unsigned APK")
    if opt.check_only:
        print('Reference certificate and unsigned candidate verified')
        return
    check(not opt.output.exists(),"Refusing to replace output")
    env=os.environ
    key=env['MUSE_KEYSTORE_FILE']
    alias=env['MUSE_KEY_ALIAS']
    cert=subprocess.check_output(['keytool','-exportcert','-keystore',key,
          '-alias',alias,'-storepass:env','MUSE_KEYSTORE_PASSWORD'])
    check(sha256(cert).hexdigest()==CERT,"Wrong signing certificate. Stopped before signing.")
    with tempfile.TemporaryDirectory(dir=opt.output.parent) as temp:
        stage=Path(temp)/'release.apk'
        subprocess.run([tool('apksigner'),'sign','--ks',key,'--ks-key-alias',alias,
          '--ks-pass','env:MUSE_KEYSTORE_PASSWORD','--key-pass','env:MUSE_KEY_PASSWORD',
          '--v4-signing-enabled','false','--out',str(stage),str(opt.candidate)],check=True)
        verify(stage)
        identity(stage,'1.3.25',455)
        subprocess.run([tool('zipalign'),'-c','-P','16','4',str(stage)],check=True)
        with stage.open('rb') as src,opt.output.open('xb') as dst:
            shutil.copyfileobj(src,dst)
    print(digest(opt.output),opt.output.name)
if __name__=='__main__': main()
