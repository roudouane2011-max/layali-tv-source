# Compiles and runs the pure-Java tests (parser, source URL builder, guard core). No Android SDK needed.
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
Set-Location $root  # source-text tests read paths relative to project root
$jh = 'C:\Program Files\Java\jdk-21.0.12.1'
if (-not (Test-Path "$jh\bin\javac.exe")) { $jh = $env:JAVA_HOME }
if (-not $jh -or -not (Test-Path "$jh\bin\javac.exe")) { throw 'JDK not found (set JAVA_HOME)' }

$out = Join-Path $root 'out-test'
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory $out | Out-Null

$pkg = Join-Path $root 'app\src\main\java\dev\layali\tv'
$g = Join-Path $pkg 'guard'
$srcs = @(
    "$pkg\Channel.java", "$pkg\M3uParser.java", "$pkg\Source.java", "$pkg\ContentFilter.java", "$pkg\SubtitleFetcher.java",
    "$pkg\XmltvParser.java", "$pkg\StreamScore.java",
    "$pkg\SyncReport.java", "$pkg\SbConfig.java", "$pkg\SbCrypto.java", "$pkg\SbJson.java", "$pkg\SbSession.java", "$pkg\SbPairing.java", "$pkg\SbMerge.java", "$pkg\WatchHistoryMerge.java", "$pkg\SbClient.java", "$pkg\StreamErrors.java", "$pkg\Catchup.java", "$pkg\HealthPolicy.java", "$pkg\UpdatePolicy.java", "$pkg\TelemetryPolicy.java", "$pkg\HeroPolicy.java", "$pkg\EpgProgramme.java", "$pkg\ImageCachePolicy.java", "$pkg\RailFocusPolicy.java", "$pkg\LogoFitPolicy.java", "$pkg\SplashMotion.java", "$pkg\FreshnessPolicy.java", "$pkg\LazyPolicy.java", "$pkg\RefreshPolicy.java", "$pkg\FreeCatalog.java", "$pkg\SleepPolicy.java", "$pkg\FavUndo.java", "$pkg\ArabicKeyboard.java", "$pkg\GuidePolicy.java", "$pkg\WatchNextPolicy.java", "$pkg\SettingsPolicy.java", "$pkg\CategoryOrderPolicy.java", "$pkg\LicencePolicy.java", "$pkg\TmdbPolicy.java", "$pkg\TopBarPolicy.java", "$pkg\HeroSnapshotPolicy.java", "$pkg\HomePolicy.java", "$pkg\MatchPolicy.java", "$pkg\NewsPolicy.java", "$pkg\DiagPolicy.java", "$pkg\TrustPolicy.java", "$pkg\PlatformCapabilities.java", "$pkg\HomeRowsSnapshotCodec.java", "$pkg\BrowseFocusPolicy.java", "$pkg\FocusDirectionPolicy.java", "$pkg\FocusLanding.java", "$pkg\NavPolicy.java", "$pkg\NetPolicy.java",
    "$g\Level.java", "$g\Event.java", "$g\Redactor.java", "$g\RollingSum.java",
    "$g\EventLog.java", "$g\Breadcrumbs.java", "$g\Diagnosis.java", "$g\BufferProfile.java", "$g\Watchdog.java",
    "$root\test\CoreTest.java", "$root\test\GuardTest.java", "$root\test\SyncTest.java", "$root\test\TvFixTest.java", "$root\test\SplashTest.java", "$root\test\FastLoadTest.java", "$root\test\LazyLoadTest.java", "$root\test\RefreshTest.java", "$root\test\SupabaseTest.java", "$root\test\Point2Test.java", "$root\test\Point1Test.java", "$root\test\Point3Test.java", "$root\test\ReportFixTest.java", "$root\test\GlassTest.java", "$root\test\FreezeTest.java", "$root\test\MoviesTest.java", "$root\test\GoldenTest.java", "$root\test\SettingsTest.java", "$root\test\LicenceTest.java", "$root\test\LanguageTest.java", "$root\test\MobileTest.java", "$root\test\EnginesTest.java", "$root\test\TmdbTest.java", "$root\test\TopBarTest.java", "$root\test\HomeV159Test.java", "$root\test\MatchTest.java", "$root\test\LiveFixTest.java", "$root\test\IdentityTest.java", "$root\test\DiagTest.java", "$root\test\TrustTest.java", "$root\test\DataGuardTest.java", "$root\test\BrowseFocusTest.java", "$root\test\CategoryPerfTest.java", "$root\test\HomeLiveLayoutTest.java", "$root\test\NavPolicyTest.java", "$root\test\NetPolicyTest.java", "$root\test\LandingTest.java"
)
& "$jh\bin\javac.exe" -encoding UTF-8 --release 17 -d $out $srcs
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
& "$jh\bin\java.exe" -cp $out dev.layali.tv.CoreTest
$c1 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.guard.GuardTest
$c2 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.SyncTest
$c3 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.TvFixTest
$c4 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.SplashTest
$c5 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.FastLoadTest
$c6 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.LazyLoadTest
$c7 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.RefreshTest
$c8 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.SupabaseTest
$c9 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.Point2Test
$c10 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.Point1Test
$c11 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.Point3Test
$c12 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.ReportFixTest
$c13 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.GlassTest
$c14 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.FreezeTest
$c15 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.MoviesTest
$c16 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.GoldenTest
$c17 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.SettingsTest
$c18 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.LicenceTest
$c19 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.LanguageTest
$c20 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.MobileTest
$c21 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.EnginesTest
$c22 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.TmdbTest
$c23 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.TopBarTest
$c24 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.HomeV159Test
$c25 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.MatchTest
$c26 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.LiveFixTest
$c27 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.IdentityTest
$c30 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.DiagTest
$c28 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.TrustTest
$c29 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.DataGuardTest
$c31 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.BrowseFocusTest
$c32 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.CategoryPerfTest
$c33 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.HomeLiveLayoutTest
$c34 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.NavPolicyTest
$c35 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.NetPolicyTest
$c36 = $LASTEXITCODE
& "$jh\bin\java.exe" -cp $out dev.layali.tv.LandingTest
$c37 = $LASTEXITCODE
$codes=@($c1,$c2,$c3,$c4,$c5,$c6,$c7,$c8,$c9,$c10,$c11,$c12,$c13,$c14,$c15,$c16,$c17,$c18,$c19,$c20,$c21,$c22,$c23,$c24,$c25,$c26,$c27,$c28,$c29,$c30,$c31,$c32,$c33,$c34,$c35,$c36,$c37)
if (($codes | Where-Object { $_ -ne 0 }).Count -gt 0) { Write-Output ('TEST GATE FAIL codes=' + ($codes -join ',')); exit 1 } else { Write-Output 'TEST GATE OK 37/37'; exit 0 }
