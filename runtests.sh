#!/bin/bash
cd /tmp/layali118 || exit 1
PKG=app/src/main/java/dev/layali/tv
JH=$HOME/workspace/tools/jdk17
rm -rf out-test && mkdir -p out-test
$JH/bin/javac -encoding UTF-8 --release 17 -d out-test \
 $PKG/Channel.java $PKG/M3uParser.java $PKG/Source.java $PKG/ContentFilter.java \
 $PKG/SubtitleFetcher.java $PKG/XmltvParser.java $PKG/StreamScore.java $PKG/SyncReport.java \
 $PKG/SbConfig.java $PKG/SbCrypto.java $PKG/SbJson.java $PKG/SbSession.java $PKG/SbPairing.java \
 $PKG/SbMerge.java $PKG/SbClient.java $PKG/StreamErrors.java $PKG/Catchup.java $PKG/HealthPolicy.java \
 $PKG/UpdatePolicy.java $PKG/TelemetryPolicy.java $PKG/HeroPolicy.java $PKG/EpgProgramme.java \
 $PKG/ImageCachePolicy.java $PKG/RailFocusPolicy.java $PKG/LogoFitPolicy.java $PKG/SplashMotion.java \
 $PKG/FreshnessPolicy.java $PKG/LazyPolicy.java $PKG/RefreshPolicy.java $PKG/FreeCatalog.java \
 $PKG/SleepPolicy.java $PKG/FavUndo.java $PKG/ArabicKeyboard.java $PKG/GuidePolicy.java \
 $PKG/WatchNextPolicy.java $PKG/guard/Level.java $PKG/guard/Event.java $PKG/guard/Redactor.java \
 $PKG/guard/RollingSum.java $PKG/guard/EventLog.java $PKG/guard/Diagnosis.java \
 $PKG/guard/BufferProfile.java $PKG/guard/Watchdog.java test/*.java || exit 1
fail=0; total=0
for t in CoreTest guard.GuardTest SyncTest TvFixTest SplashTest FastLoadTest LazyLoadTest \
         RefreshTest SupabaseTest Point2Test Point1Test Point3Test ReportFixTest GlassTest \
         FreezeTest MoviesTest GoldenTest; do
  out=$($JH/bin/java -cp out-test dev.layali.tv.$t); rc=$?
  echo "$out"
  [ $rc -ne 0 ] && fail=1
done
exit $fail
