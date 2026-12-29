# Adinize for Android

Opens your app on the screen an Adinize smart link names. It works when the
app is already installed, and on the app's first launch after someone taps a
link, installs the app from Google Play and opens it.

You make the links in Adinize, on your own link domain such as
`go.example.com`. Adinize serves the file Google reads to trust that domain.

## Install

Add the library from Maven Central to your app module's `build.gradle.kts`:

```kotlin
dependencies {
    implementation("io.udin:adinize:0.1.0")
}
```

The library needs Android 5.0 (API 21) or later. It depends on Google's
Play Install Referrer library 2.2 and the Kotlin standard library.

From version 0.1.1, it works with Kotlin 1.7 or later and Android Gradle
plugin 7.0 or later, and it adds the internet permission to your app. Version
0.1.0 needs Kotlin 2.3 or later, Android Gradle plugin 7.4 or later and JDK 17
or later, and your app must ask for `android.permission.INTERNET` itself.

## Set up the link domain

1. In Adinize, open your pixel's App links page. Enter your package name and
   the SHA-256 fingerprints of your signing certificates. With Play App
   Signing, copy them from Play Console, Release, Setup, App signing.
2. Add the CNAME and TXT records the page shows, and press Check domain.
3. Add an App Link filter to the activity that opens links:

```xml
<intent-filter android:autoVerify="true">
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="https" android:host="go.example.com" />
</intent-filter>
```

## Use it

Every call does network work: run it off the main thread.

```kotlin
val adinize = Adinize(context, linkDomain = "go.example.com")

// A link the app was opened with:
adinize.link(intent.data)?.let { router.open(it.path) }   // such as "/product/42"

// Once, at first launch:
adinize.firstLaunchLink(trackingAllowed = allowed)?.let { router.open(it.path) }
```

`firstLaunchLink()` reads Google Play's install referrer, which carries the
click from the link's page, so the match is exact. It runs until it gets an
answer: a failed call (offline, a busy server, Google Play not ready) tries
again at the next launch, and after an answer it returns null with no network
call. A call on the main thread throws.

`allowed` is the person's own answer about ad tracking:

- `true` when they allowed it.
- `false` when they said no. The ad platforms then get the install without the
  ad that brought it, and none of the sign-ups or payments this library
  reports. Adinize still counts them in its own reports. A later `true` does
  not change this. Adinize still passes on the events your own backend sends
  for the ad platforms, so hold those back yourself after a no.
- `null`, or no argument, when your app never asked. The install then still
  counts for its ad on the ad platforms.

Before version 0.2.0, `false` and no argument mean the same: Adinize reads both
as "never asked". To pass on a person's no, use 0.2.0 or later.

## Count sign-ups and purchases for the ad

From version 0.2.0. Tell Adinize when a person signs up and when they buy, and
its reports show which ad brought each paying user.

```kotlin
// Once, when the account exists:
adinize.signedUp(trackingAllowed = allowed)

// Start each purchase with the install id:
val params = BillingFlowParams.newBuilder()
    .setProductDetailsParamsList(products)
    .setObfuscatedAccountId(adinize.installId)
    .build()

// Then, for a purchase whose state is PURCHASED:
adinize.purchased(purchase.purchaseToken, trackingAllowed = allowed)
```

- Pass `installId` with every purchase. Google Play then names the install in
  each renewal and refund too, so Adinize counts them for the same ad.
- The app sends no price. Adinize asks Google Play what was paid, with the
  Google Play account you connect in Adinize. A test purchase never counts.
- Call `firstLaunchLink()` first. It ties the install to its ad, so until it has
  its answer both calls throw `AdinizeFirstLaunchException`.
- After an exception, call again later: the same sign-up or purchase counts
  once.
- One call with `trackingAllowed = false` holds for everything this install does
  later. When a person says no after they signed up, call
  `signedUp(trackingAllowed = false)` again: it counts no second sign-up.
- If your app already sets its own obfuscated account id, keep it.
  `purchased` then still ties the purchase to the install.

## Keep the campaign on later events

`adinize.installId` is a random id kept until the app is deleted. Send it to
your backend, and pass it as `anon_id` and `visitor_id` with the events your
backend sends to Adinize. Those events then keep the campaign of the link
that brought the install.

## What the SDK sends

- The link's address, to read its screen: `GET https://<link domain>/_adinize/v1/links/<slug>`.
- At first launch: the install id, `android`, the click's token read from
  Google Play's referrer, the Android version and, when your app passes it, the
  person's answer about ad tracking:
  `POST https://<link domain>/_adinize/v1/installs`.
- When your app calls `signedUp` or `purchased`: the install id, `android`, the
  Android version, the person's answer about ad tracking when your app passes
  it and, for a purchase, Google Play's purchase token: `POST https://<link domain>/_adinize/v1/events`.

Each request carries the user agent `adinize-android/` and the SDK's
version, never the phone's own. The server sees the phone's network address, as with any
request, and uses it only to limit how often one address may call.

## Release

This section is for whoever publishes the library as `io.udin:adinize`. A
version on Maven Central can't be changed or removed.

You need the account that owns the `io.udin` name, and a GPG key whose public
half is on a key server.

Once per machine, create a user token at <https://central.sonatype.com/usertoken>.
Put its two values in `~/.gradle/gradle.properties`, your own file outside
this repository:

```properties
mavenCentralUsername=<token username>
mavenCentralPassword=<token password>
```

For each version:

1. Set `adinize` in `gradle/libs.versions.toml` to the new version, and merge
   that into `main`.
2. Check out an up-to-date `main` and run `bin/check-publish`. It sends
   nothing: it runs the tests, signs a local copy with a throwaway key, checks
   every file, and builds the small app in `compat-app` against that copy with
   the oldest and the newest Kotlin we support.
3. Publish, in zsh, with your key's id from
   `gpg --list-secret-keys --keyid-format long`:

```sh
export GPG_TTY=$(tty)
read -rs "ORG_GRADLE_PROJECT_signingInMemoryKeyPassword?Key passphrase: " && echo
export ORG_GRADLE_PROJECT_signingInMemoryKeyPassword

ORG_GRADLE_PROJECT_signingInMemoryKey="$(gpg --armor --export-secret-keys <key id>)" \
  ./gradlew publishAndReleaseToMavenCentral --no-daemon

unset ORG_GRADLE_PROJECT_signingInMemoryKeyPassword
```

The command refuses to run with uncommitted changes. It uploads the files, and
Maven Central checks them and releases the version. To look at the upload before it goes out, run
`publishToMavenCentral` instead. Then press Publish at
<https://central.sonatype.com/publishing/deployments>.

After the release, tag the commit with the version, and put the new version in
the `implementation` line under "Install".

## Licence

MIT. See `LICENSE`.
