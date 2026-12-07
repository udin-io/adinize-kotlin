# Adinize for Android

Opens your app on the screen an Adinize smart link names. It works when the
app is already installed, and on the app's first launch after someone taps a
link, installs the app from Google Play and opens it.

You make the links in Adinize, on your own link domain such as
`go.example.com`. Adinize serves the file Google reads to trust that domain.

## Install

The library needs Android 5.0 (API 21) or later. Its one dependency is
Google's Play Install Referrer library 2.2.

Until the first release is on Maven Central, build it from this repository:

```sh
./gradlew :adinize:assembleRelease
```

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
adinize.firstLaunchLink()?.let { router.open(it.path) }
```

`firstLaunchLink()` reads Google Play's install referrer, which carries the
click from the link's page, so the match is exact. It runs until it gets an
answer: a failed call (offline, a busy server, Google Play not ready) tries
again at the next launch, and after an answer it returns null with no network
call. A call on the main thread throws.

Pass `firstLaunchLink(trackingAllowed = true)` only when the person allows
ad tracking. Adinize then tells the ad platforms the install allows it;
without it, the install goes to them with tracking marked off.

## Keep the campaign on later events

`adinize.installId` is a random id kept until the app is deleted. Send it to
your backend, and pass it as `anon_id` and `visitor_id` with the events your
backend sends to Adinize. Those events then keep the campaign of the link
that brought the install.

## What the SDK sends

- The link's address, to read its screen: `GET https://<link domain>/_adinize/v1/links/<slug>`.
- At first launch: the install id, `android`, the click's token read from
  Google Play's referrer, the Android version and whether tracking is
  allowed: `POST https://<link domain>/_adinize/v1/installs`.

Each request carries the user agent `adinize-android/0.1.0`, never the
phone's own. The server sees the phone's network address, as with any
request, and uses it only to limit how often one address may call.

## Licence

MIT. See `LICENSE`.
