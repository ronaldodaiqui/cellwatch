// Runs after `npx cap add android`: adds the widget's native code and fixes signing and version numbers.
import { cpSync, readFileSync, writeFileSync, existsSync } from 'node:fs';

const run = process.env.RUN_NUMBER || '1';
const main = 'android/app/src/main';

// 1. Native sources and resources (overwrites the generated MainActivity with one that registers the widget bridge).
cpSync('android-src/java', `${main}/java`, { recursive: true });
cpSync('android-src/res', `${main}/res`, { recursive: true });

// 2. app/build.gradle: one fixed signing key so every build installs as an update, version numbers, WorkManager.
const gp = 'android/app/build.gradle';
let g = readFileSync(gp, 'utf8');
const must = (cond, what) => { if (!cond) { console.error('patch-android: could not ' + what); process.exit(1); } };
must(/versionCode 1\b/.test(g), 'find versionCode');
g = g.replace(/versionCode 1\b/, `versionCode ${run}`).replace(/versionName "1\.0"/, `versionName "1.${run}"`);
must(g.includes('    buildTypes {'), 'find buildTypes');
must(existsSync('debug.keystore'), 'find app/debug.keystore');
g = g.replace('    buildTypes {', `    signingConfigs {
        ferro {
            storeFile file('../../debug.keystore')
            storePassword 'android'
            keyAlias 'androiddebugkey'
            keyPassword 'android'
        }
    }
    buildTypes {
        debug {
            signingConfig signingConfigs.ferro
        }`);
must(g.includes('dependencies {'), 'find dependencies');
g = g.replace('dependencies {', 'dependencies {\n    implementation "androidx.work:work-runtime:2.9.1"');
writeFileSync(gp, g);

// 3. Manifest: register the widget.
const mp = `${main}/AndroidManifest.xml`;
let m = readFileSync(mp, 'utf8');
must(m.includes('</application>'), 'find </application>');
m = m.replace('</application>', `
        <receiver
            android:name=".FerroWidget"
            android:exported="false"
            android:label="@string/ferro_widget_label">
            <intent-filter>
                <action android:name="android.appwidget.action.APPWIDGET_UPDATE" />
            </intent-filter>
            <meta-data
                android:name="android.appwidget.provider"
                android:resource="@xml/ferro_widget_info" />
        </receiver>
        <activity
            android:name=".WidgetOpenActivity"
            android:exported="true"
            android:excludeFromRecents="true"
            android:noHistory="true"
            android:taskAffinity=""
            android:theme="@android:style/Theme.Translucent.NoTitleBar">
            <intent-filter>
                <action android:name="android.appwidget.action.APPWIDGET_CONFIGURE" />
            </intent-filter>
        </activity>
    </application>`);
writeFileSync(mp, m);
console.log(`patch-android: version 1.${run}, fixed signing key, widget added`);
