param([string]$Keystore="$env:USERPROFILE\.android\debug.keystore",[string]$StorePass='android')
$ErrorActionPreference='Stop'
if(!$env:JAVA_HOME -or !$env:ANDROID_HOME){throw '请先设置 JAVA_HOME 和 ANDROID_HOME'}
$tools="$env:ANDROID_HOME\build-tools\35.0.0"
$jar="$env:ANDROID_HOME\platforms\android-35\android.jar"
$java="$env:JAVA_HOME\bin"
$oldPath=$env:Path
$env:Path="$java;$env:Path"
function Check([string]$step){if($LASTEXITCODE){throw "$step 失败"}}
Push-Location $PSScriptRoot
try{
  if(!(Test-Path $Keystore)){
    New-Item -ItemType Directory -Force (Split-Path $Keystore) | Out-Null
    & "$java\keytool.exe" -genkeypair -keystore $Keystore -storepass $StorePass -keypass $StorePass -alias androiddebugkey -keyalg RSA -validity 10000 -dname 'CN=Android Debug'
    Check '生成签名密钥'
  }
  if(Test-Path build){Remove-Item build -Recurse}
  New-Item -ItemType Directory build\classes | Out-Null
  & "$tools\aapt2.exe" compile --dir res -o build/res.zip; Check '编译资源'
  & "$tools\aapt2.exe" link -I $jar --manifest AndroidManifest.xml -o build/base.apk build/res.zip; Check '链接资源'
  & "$java\javac.exe" -encoding UTF-8 --release 11 -classpath $jar -d build/classes src/local/rn/photodrop/Share.java src/local/rn/photodrop/Setup.java; Check '编译 Java'
  & "$java\jar.exe" cf build/code.jar -C build/classes .; Check '打包 class'
  & "$tools\d8.bat" --min-api 31 --lib $jar --output build build/code.jar; Check '生成 dex'
  & "$java\jar.exe" uf build/base.apk -C build classes.dex; Check '写入 dex'
  & "$tools\zipalign.exe" -f 4 build/base.apk build/aligned.apk; Check '对齐'
  & "$tools\apksigner.bat" sign --ks $Keystore --ks-pass "pass:$StorePass" --out build/PhotoDrop.apk build/aligned.apk; Check '签名'
  & "$tools\apksigner.bat" verify build/PhotoDrop.apk; Check '验证签名'
}finally{Pop-Location;$env:Path=$oldPath}
