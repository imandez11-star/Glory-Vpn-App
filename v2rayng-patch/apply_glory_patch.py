#!/usr/bin/env python3
"""
Glory VPN deterministic patcher for official 2dust/v2rayNG source tree.
- Injects Glory VPN Jetpack Compose Material 3 Login Gate (minimal UI + QR Scanner),
  Cloudflare API checker + client-side VPN traffic accounting (POST /api/app/usage/{token}),
  exact Persian Jalali calendar, MMKV auto-import, native Bypass Iran routing rules,
  Pinned Favorite Servers, Split Tunneling, Navigation Drawer, Auto-Best Server,
  Auto-Ping sorting, Dark/Light themes, and Live Logs & Diagnostics screens.
- Bundles Vazirmatn, Space Grotesk, and JetBrains Mono fonts + banner & launcher icons
  using collision-free resource names.
- Upgrades NotificationManager.kt for rich Glory VPN notification (chronometer, brand color,
  clean speed formatting, tap-to-open GloryDashboardActivity, and exact proxy traffic hook).
- Patches versionCode / versionName monotonically so future APKs update seamlessly in-place.
- Moves MAIN/LAUNCHER intent filter solely to GloryLoginActivity.
"""

import argparse
import re
import shutil
from pathlib import Path


def patch_manifest(manifest_path: Path) -> None:
    xml = manifest_path.read_text(encoding="utf-8")

    # Remove MAIN/LAUNCHER & MAIN/LEANBACK_LAUNCHER intent-filters from original activities
    launcher_pattern = re.compile(
        r"<intent-filter>\s*"
        r"<action\s+android:name=\"android\.intent\.action\.MAIN\"\s*/>\s*"
        r"<category\s+android:name=\"android\.intent\.category\.(?:LAUNCHER|LEANBACK_LAUNCHER)\"\s*/>\s*"
        r"</intent-filter>",
        re.DOTALL,
    )
    xml = launcher_pattern.sub("", xml)

    # Remove any previous Glory entries if re-running idempotently
    xml = re.sub(
        r"<!-- GLORY_VPN_ACTIVITIES_START -->.*?<!-- GLORY_VPN_ACTIVITIES_END -->",
        "",
        xml,
        flags=re.DOTALL,
    )

    # Ensure REQUEST_INSTALL_PACKAGES is declared for sideloaded GitHub Releases in-app APK updater
    if "android.permission.REQUEST_INSTALL_PACKAGES" not in xml:
        xml = xml.replace(
            "<application",
            '    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />\n\n    <application',
            1,
        )

    glory_activities = """
        <!-- GLORY_VPN_ACTIVITIES_START -->
        <activity
            android:name="com.v2ray.ang.glory.GloryLoginActivity"
            android:exported="true"
            android:label="@string/app_name"
            android:theme="@style/Theme.GloryVPN"
            android:windowSoftInputMode="adjustResize">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
            </intent-filter>
        </activity>
        <activity
            android:name="com.v2ray.ang.glory.GloryDashboardActivity"
            android:exported="false"
            android:launchMode="singleTask"
            android:label="@string/app_name"
            android:theme="@style/Theme.GloryVPN" />
        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="${applicationId}.gloryupdater"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data
                android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/glory_update_paths" />
        </provider>
        <service
            android:name="com.v2ray.ang.glory.GloryPresenceService"
            android:exported="false"
            android:stopWithTask="false" />
        <!-- GLORY_VPN_ACTIVITIES_END -->
    """

    if "</application>" not in xml:
        raise RuntimeError(f"Missing </application> tag in {manifest_path}")

    xml = xml.replace("</application>", f"{glory_activities}\n    </application>", 1)
    manifest_path.write_text(xml, encoding="utf-8")

    # Write self-contained Compose activity theme so upstream v2rayNG style renames never break builds
    values_dir = manifest_path.parent / "res" / "values"
    values_dir.mkdir(parents=True, exist_ok=True)
    (values_dir / "glory_styles.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<resources>\n'
        '    <style name="Theme.GloryVPN" parent="@android:style/Theme.DeviceDefault.NoActionBar">\n'
        '        <item name="android:windowBackground">#060A13</item>\n'
        '        <item name="android:statusBarColor">@android:color/transparent</item>\n'
        '        <item name="android:navigationBarColor">@android:color/transparent</item>\n'
        '    </style>\n'
        '</resources>\n',
        encoding="utf-8",
    )

    # Write FileProvider paths resource for in-app downloaded update APKs
    xml_dir = manifest_path.parent / "res" / "xml"
    xml_dir.mkdir(parents=True, exist_ok=True)
    (xml_dir / "glory_update_paths.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<paths xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <cache-path name="glory_updates" path="updates/" />\n'
        '</paths>\n',
        encoding="utf-8",
    )
    print("[GloryPatch] Patched AndroidManifest.xml -> GloryLoginActivity + Theme.GloryVPN + FileProvider updater")


def patch_strings(res_dir: Path) -> None:
    for strings_file in res_dir.glob("values*/strings.xml"):
        content = strings_file.read_text(encoding="utf-8")
        updated = re.sub(
            r'(<string\s+name="app_name"[^>]*>).*?(</string>)',
            r"\1Glory VPN\2",
            content,
            flags=re.DOTALL,
        )
        if updated != content:
            strings_file.write_text(updated, encoding="utf-8")

    shortcuts_xml = res_dir / "xml" / "shortcuts.xml"
    if shortcuts_xml.exists():
        sc = shortcuts_xml.read_text(encoding="utf-8")
        sc = sc.replace('android:targetPackage="com.v2ray.ang"', 'android:targetPackage="com.gloryvpn.client"')
        shortcuts_xml.write_text(sc, encoding="utf-8")

    print("[GloryPatch] Updated app_name to 'Glory VPN' across resource locales")


def copy_visual_assets_and_fonts(repo_root: Path, v2ray_res_dir: Path) -> None:
    src_res = repo_root / "app" / "src" / "main" / "res"
    if not src_res.exists():
        print("[GloryPatch] Source res dir not found; skipping asset copy")
        return

    dst_drawable = v2ray_res_dir / "drawable"
    dst_drawable.mkdir(parents=True, exist_ok=True)

    # 1. Copy Glory VPN fonts with collision-free resource names
    src_font = src_res / "font"
    dst_font = v2ray_res_dir / "font"
    dst_font.mkdir(parents=True, exist_ok=True)
    for src_name, dst_name in [
        ("vazirmatn.ttf", "glory_vazirmatn.ttf"),
        ("space_grotesk.ttf", "glory_space_grotesk.ttf"),
        ("jetbrains_mono.ttf", "glory_jetbrains_mono.ttf"),
    ]:
        f = src_font / src_name
        if f.exists():
            shutil.copy2(f, dst_font / dst_name)
    print("[GloryPatch] Installed Vazirmatn, Space Grotesk & JetBrains Mono fonts")

    # 2. Copy login atmospheric banner
    banner_src = src_res / "drawable" / "img_glory_banner_1797451479285.jpg"
    if banner_src.exists():
        shutil.copy2(banner_src, dst_drawable / "glory_banner.jpg")

    # 3. Copy adaptive & legacy launcher icons cleanly
    icon_art = src_res / "drawable" / "ic_glory_icon_art.png"
    if icon_art.exists():
        shutil.copy2(icon_art, dst_drawable / "glory_icon_art.png")

        (dst_drawable / "glory_launcher_bg.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
            '    <solid android:color="#060A13" />\n'
            '</shape>\n',
            encoding="utf-8",
        )
        (dst_drawable / "glory_launcher_fg.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<layer-list xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <item android:width="66dp" android:height="66dp" '
            'android:drawable="@drawable/glory_icon_art" android:gravity="center" />\n'
            '</layer-list>\n',
            encoding="utf-8",
        )

        dst_anydpi = v2ray_res_dir / "mipmap-anydpi-v26"
        dst_anydpi.mkdir(parents=True, exist_ok=True)
        adaptive_xml = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <background android:drawable="@drawable/glory_launcher_bg" />\n'
            '    <foreground android:drawable="@drawable/glory_launcher_fg" />\n'
            '</adaptive-icon>\n'
        )
        (dst_anydpi / "ic_launcher.xml").write_text(adaptive_xml, encoding="utf-8")
        (dst_anydpi / "ic_launcher_round.xml").write_text(adaptive_xml, encoding="utf-8")

    for density in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
        src_mip = src_res / f"mipmap-{density}"
        dst_mip = v2ray_res_dir / f"mipmap-{density}"
        if src_mip.exists():
            dst_mip.mkdir(parents=True, exist_ok=True)
            for old in dst_mip.glob("ic_launcher*.webp"):
                old.unlink()
            for png in src_mip.glob("ic_launcher*.png"):
                shutil.copy2(png, dst_mip / png.name)

    print("[GloryPatch] Installed Glory VPN icons and banner cleanly")


def patch_notification_manager(v2ray_app_dir: Path) -> None:
    nm_path = (
        v2ray_app_dir / "src" / "main" / "java" / "com" / "v2ray" / "ang" / "handler" / "NotificationManager.kt"
    )
    if not nm_path.exists():
        print("[GloryPatch] NotificationManager.kt not found; skipping notification upgrade")
        return

    src = nm_path.read_text(encoding="utf-8")

    # 1. Tap notification opens GloryDashboardActivity instead of v2rayNG MainActivity
    src = src.replace(
        "Intent(service, MainActivity::class.java)",
        "Intent(service, com.v2ray.ang.glory.GloryDashboardActivity::class.java)",
    )

    # 2. Polish notification title, chronometer, subtext, and Glory VPN accent color
    old_title = '.setContentTitle(currentConfig?.remarks ?: service.getString(R.string.app_name))'
    new_title = (
        '.setContentTitle("⚡ Glory VPN • ${currentConfig?.remarks ?: service.getString(R.string.app_name)}")\n'
        '            .setSubText("متصل و ایمن • Connected")\n'
        '            .setColor(0xFF0284C7.toInt())'
    )
    if old_title in src:
        src = src.replace(old_title, new_title, 1)

    old_when = ".setShowWhen(false)"
    new_when = ".setShowWhen(true)\n            .setUsesChronometer(true)"
    if old_when in src:
        src = src.replace(old_when, new_when, 1)

    # 3. Cleaner speed line formatting + exact proxy-outbound traffic accounting hook
    traffic_hook = (
        '            try {\n'
        '                com.v2ray.ang.glory.GloryTrafficTracker.recordDaemonProxySpeed(up.toLong(), down.toLong())\n'
        '            } catch (_: Throwable) {\n'
        '            }'
    )
    old_speed = 'text.append("•  ${up.toLong().toSpeedString()}↑  ${down.toLong().toSpeedString()}↓\\n")'
    new_speed = (
        'text.append("  ▲ ${up.toLong().toSpeedString()}  •  ▼ ${down.toLong().toSpeedString()}\\n")\n'
        + traffic_hook
    )
    if old_speed in src and "GloryTrafficTracker.recordDaemonProxySpeed" not in src:
        src = src.replace(old_speed, new_speed, 1)

    nm_path.write_text(src, encoding="utf-8")
    print("[GloryPatch] Upgraded NotificationManager.kt -> Glory VPN UI + exact proxy traffic meter hook")


def patch_gradle(app_dir: Path, version_code: int | None = None, version_name: str | None = None) -> None:
    gradle_kts = app_dir / "build.gradle.kts"
    gradle_groovy = app_dir / "build.gradle"
    target = gradle_kts if gradle_kts.exists() else gradle_groovy
    if not target.exists():
        raise RuntimeError(f"No build.gradle(.kts) found in {app_dir}")

    text = target.read_text(encoding="utf-8")
    text = re.sub(r'applicationId\s*=\s*"com\.v2ray\.ang"', 'applicationId = "com.gloryvpn.client"', text)
    text = re.sub(r'applicationId\s+"com\.v2ray\.ang"', 'applicationId "com.gloryvpn.client"', text)
    if '"com.gloryvpn.client"' not in text:
        raise RuntimeError(f"Failed to patch applicationId to com.gloryvpn.client in {target}")

    if version_code is not None and version_code > 0:
        vc_count = 0
        text, n1 = re.subn(r"(\bversionCode\s*=\s*)\d+", rf"\g<1>{version_code}", text, count=1)
        vc_count += n1
        if vc_count == 0:
            text, n2 = re.subn(r"(\bversionCode\s+)\d+", rf"\g<1>{version_code}", text, count=1)
            vc_count += n2
        if vc_count == 0:
            raise RuntimeError(f"Failed to patch defaultConfig versionCode in {target}")

        # Normalize any ABI split versionCodeOverride so arm64-v8a, armeabi-v7a, and universal
        # all share the exact same monotonic versionCode (prevents downgrade errors when switching variants)
        text = re.sub(
            r"(\bversionCodeOverride\s*=\s*)[^\r\n]+",
            rf"\g<1>{version_code}",
            text,
        )
        text = re.sub(
            r"(\.versionCode\.set\()[^)\r\n]+(\))",
            rf"\g<1>{version_code}\2",
            text,
        )

    if version_name:
        safe_name = version_name.replace('"', "").strip()
        text = re.sub(r'(\bversionName\s*=\s*)"[^"]*"', rf'\g<1>"{safe_name}"', text, count=1)
        text = re.sub(r'(\bversionName\s+)"[^"]*"', rf'\g<1>"{safe_name}"', text, count=1)

    if target.name.endswith(".kts") and "checkReleaseBuilds" not in text:
        lint_block = "\n    lint {\n        checkReleaseBuilds = false\n        abortOnError = false\n    }\n"
        text = re.sub(r"(android\s*\{)", rf"\1{lint_block}", text, count=1)

    target.write_text(text, encoding="utf-8")
    print(
        f"[GloryPatch] Patched {target.name} "
        f"(applicationId=com.gloryvpn.client, versionCode={version_code}, versionName={version_name}; "
        f"normalized ABI versionCodeOverride for seamless in-place updates)"
    )


def copy_glory_sources(repo_root: Path, v2ray_app_dir: Path) -> None:
    kotlin_root = v2ray_app_dir / "src" / "main" / "java"
    if not (kotlin_root / "com" / "v2ray" / "ang").exists():
        kotlin_root = v2ray_app_dir / "src" / "main" / "kotlin"

    dst_pkg = kotlin_root / "com" / "v2ray" / "ang" / "glory"
    dst_pkg.mkdir(parents=True, exist_ok=True)

    src_dir = repo_root / "v2rayng-patch" / "src"
    for kt_file in sorted(src_dir.glob("*.kt")):
        shutil.copy2(kt_file, dst_pkg / kt_file.name)
        print(f"[GloryPatch] Injected {kt_file.name} -> {dst_pkg}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Apply Glory VPN patch onto 2dust/v2rayNG source tree")
    parser.add_argument("repo_root", help="Path to Glory VPN repository root")
    parser.add_argument("v2rayng_root", help="Path to cloned 2dust/v2rayNG root")
    parser.add_argument("--version-code", type=int, default=None, help="Monotonic integer versionCode for seamless upgrades")
    parser.add_argument("--version-name", type=str, default=None, help="Semantic versionName string")
    args = parser.parse_args()

    repo_root = Path(args.repo_root).resolve()
    v2ray_root = Path(args.v2rayng_root).resolve()
    v2ray_app_dir = v2ray_root / "V2rayNG" / "app"
    if not v2ray_app_dir.exists():
        v2ray_app_dir = v2ray_root / "app"
    if not v2ray_app_dir.exists():
        raise RuntimeError(f"Could not locate v2rayNG app directory under {v2ray_root}")

    copy_glory_sources(repo_root, v2ray_app_dir)
    copy_visual_assets_and_fonts(repo_root, v2ray_app_dir / "src" / "main" / "res")
    patch_strings(v2ray_app_dir / "src" / "main" / "res")
    patch_manifest(v2ray_app_dir / "src" / "main" / "AndroidManifest.xml")
    patch_notification_manager(v2ray_app_dir)
    patch_gradle(v2ray_app_dir, version_code=args.version_code, version_name=args.version_name)
    print("[GloryPatch] Glory VPN patch applied successfully!")


if __name__ == "__main__":
    main()
