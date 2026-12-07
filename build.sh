#!/bin/sh
# usage: KS=path KSPASS_FILE=path ./build.sh  (unsigned build if KS unset)
set -e
SDK=${SDK:-$HOME/sdk}; BT=$SDK/android-14; AJ=$SDK/android-10/android.jar
[ -d $BT ] || BT=$(ls -d $SDK/android-*/ | head -1)
rm -rf out && mkdir -p out/gen out/classes out/dex
$BT/aapt2 compile --dir res -o out/compiled.zip
$BT/aapt2 link -o out/base.apk -I $AJ --manifest AndroidManifest.xml --java out/gen out/compiled.zip
java -jar $SDK/ecj-3.33.0.jar -1.8 -encoding UTF-8 -nowarn -cp $AJ -d out/classes $(find src out/gen -name '*.java')
$BT/d8 --min-api 21 --lib $AJ --output out/dex $(find out/classes -name '*.class')
cp out/base.apk out/unsigned.apk
(cd out/dex && zip -qX ../unsigned.apk classes.dex)
$BT/zipalign -f 4 out/unsigned.apk out/aligned.apk
if [ -n "$KS" ]; then
  $BT/apksigner sign --ks "$KS" --ks-key-alias xiso --ks-pass file:"$KSPASS_FILE" --out out/XISO-Extractor.apk out/aligned.apk
  $BT/apksigner verify --print-certs out/XISO-Extractor.apk | head -3
fi
ls -la out/*.apk
