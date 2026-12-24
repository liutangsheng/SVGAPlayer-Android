# SVGAPlayer

[简体中文](./readme.zh.md)

[![Maven Central](https://img.shields.io/maven-central/v/io.github.liutangsheng/svgaplayer)](https://central.sonatype.com/artifact/io.github.liutangsheng/svgaplayer)

## Introduce

SVGAPlayer is a light-weight animation renderer. You use [tools](http://svga.io/designer.html) to export `svga` file from `Adobe Animate CC` or `Adobe After Effects`, and then use SVGAPlayer to render animation on mobile application.

`SVGAPlayer-Android` render animation natively via Android Canvas Library, brings you a high-performance, low-cost animation experience.

This repository is an actively maintained fork of [yyued/SVGAPlayer-Android](https://github.com/yyued/SVGAPlayer-Android), migrated to **AndroidX** and **AGP 9.3.3 / Gradle 9.5.0**, with performance, memory, and resource-safety improvements, and published to **Maven Central**.

If wonder more information, go to this [website](http://svga.io/).

### Requirements

- Android `minSdk` >= 23
- AndroidX

## Usage

Here introduce `SVGAPlayer-Android` usage. Wonder exporting usage? Click [here](http://svga.io/designer.html).

### Install Via Gradle

This library is hosted on **Maven Central**. Make sure `mavenCentral()` is configured in your project repositories:

```groovy
repositories {
    google()
    mavenCentral()
}
```

Then, add the dependency to your module's `build.gradle` (or `build.gradle.kts`):

```groovy
implementation 'io.github.liutangsheng:svgaplayer:1.1.0'
```

```kotlin
implementation("io.github.liutangsheng:svgaplayer:1.1.0")
```

### Static Parser Support
Perser#shareParser should be init(context) in Application or other Activity.
Otherwise it will report an error:
`Log.e("SVGAParser", "在配置 SVGAParser context 前, 无法解析 SVGA 文件。")`


### Matte Support
Head on over to [Dynamic · Matte Layer](https://github.com/yyued/SVGAPlayer-Android/wiki/Dynamic-%C2%B7-Matte-Layer)

### Proguard-rules

```
-keep class com.squareup.wire.** { *; }
-keep class com.opensource.svgaplayer.proto.** { *; }
```

### Locate files

SVGAPlayer could load svga file from Android `assets` directory or remote server.

### Using XML

You may use `layout.xml` to add a `SVGAImageView`.

```xml
<?xml version="1.0" encoding="utf-8"?>
<RelativeLayout xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:orientation="vertical"
    android:layout_width="match_parent"
    android:layout_height="match_parent">

    <com.opensource.svgaplayer.SVGAImageView
        android:layout_height="match_parent"
        android:layout_width="match_parent"
        app:source="posche.svga"
        app:autoPlay="true"
        android:background="#000" />

</RelativeLayout>
```

The following attributes is allowable:

#### source: String

The svga file path, provide a path relative to Android assets directory, or provide a http url.

#### autoPlay: Boolean

Defaults to `true`.

After animation parsed, plays animation automatically.

#### loopCount: Int

Defaults to `0`.

How many times should animation loops. `0` means Infinity Loop.

#### ~~clearsAfterStop: Boolean~~

Defaults to `false`.When the animation is finished, whether to clear the canvas and the internal data of SVGAVideoEntity.
It is no longer recommended. Developers can control resource release through clearAfterDetached, or manually control resource release through SVGAVideoEntity#clear

#### clearsAfterDetached: Boolean

Defaults to `false`.Clears canvas and the internal data of SVGAVideoEntity after SVGAImageView detached.

#### fillMode: String

Defaults to `Forward`. Could be `Forward`, `Backward`, `Clear`.

`Forward` means animation will pause on last frame after finished.

`Backward` means animation will pause on first frame after finished.

`Clear` after the animation is played, all the canvas content is cleared, but it is only the canvas and does not involve the internal data of SVGAVideoEntity.

### Using code

You may use code to add `SVGAImageView` either.

#### Create a `SVGAImageView` instance.

```kotlin
SVGAImageView imageView = new SVGAImageView(this);
```

#### Declare a static Parser instance.

```kotlin
parser = SVGAParser.shareParser()
```

#### Init parser instance 

You should initialize the parser instance with context before usage.
```
SVGAParser.shareParser().init(this);
```

Otherwise it will report an error:
`Log.e("SVGAParser", "在配置 SVGAParser context 前, 无法解析 SVGA 文件。")`

You can also create `SVGAParser` instance by yourself.

#### Create a `SVGAParser` instance, parse from assets like this.

```kotlin
parser = new SVGAParser(this);
// The third parameter is a default parameter, which is null by default. If this method is set, the audio parsing and playback will not be processed internally. The audio File instance will be sent back to the developer through PlayCallback, and the developer will control the audio playback and playback. stop
parser.decodeFromAssets("posche.svga", object : SVGAParser.ParseCompletion {
    // ...
}, object : SVGAParser.PlayCallback {
    // The default is null, can not be set
})
```

#### Create a `SVGAParser` instance, parse from remote server like this.

```kotlin
parser = new SVGAParser(this);
// The third parameter is a default parameter, which is null by default. If this method is set, the audio parsing and playback will not be processed internally. The audio File instance will be sent back to the developer through PlayCallback, and the developer will control the audio playback and playback. stop
parser.decodeFromURL(new URL("https://github.com/yyued/SVGA-Samples/blob/master/posche.svga?raw=true"), new SVGAParser.ParseCompletion() {
    // ...
}, object : SVGAParser.PlayCallback {
    // The default is null, can not be set
})
```

#### Create a `SVGADrawable` instance then set to `SVGAImageView`, play it as you want.

```kotlin
parser = new SVGAParser(this);
parser.decodeFromURL(..., new SVGAParser.ParseCompletion() {
    @Override
    public void onComplete(@NotNull SVGAVideoEntity videoItem) {
        SVGADrawable drawable = new SVGADrawable(videoItem);
        imageView.setImageDrawable(drawable);
        imageView.startAnimation();
    }
    @Override
    public void onError() {

    }
});
```

### Cache

`SVGAParser` will not manage any cache, you need to setup cacher by yourself.

#### Setup HttpResponseCache

`SVGAParser` depends on `URLConnection`, `URLConnection` uses `HttpResponseCache` to cache things.

Add codes to `Application.java:onCreate` to setup cacher.

```kotlin
val cacheDir = File(context.applicationContext.cacheDir, "http")
HttpResponseCache.install(cacheDir, 1024 * 1024 * 128)
```

### SVGALogger
Updated the internal log output, which can be managed and controlled through SVGALogger. It is not activated by default. Developers can also implement the ILogger interface to capture and collect logs externally to facilitate troubleshooting
Set whether the log is enabled through the `setLogEnabled` method
Inject a custom ILogger implementation class through the `injectSVGALoggerImp` method


```kotlin

// By default, SVGA will not output any log, so you need to manually set it to true
SVGALogger.setLogEnabled(true)

// If you want to collect the output log of SVGA, you can obtain it in the following way
SVGALogger.injectSVGALoggerImp(object: ILogger {
// Implement related interfaces to receive log
})
```

### SVGASoundManager
Added SVGASoundManager to control SVGA audio, you need to manually call the init method to initialize, otherwise follow the default audio loading logic.
In addition, through SVGASoundManager#setVolume, you can control the volume of SVGA playback. The range is [0f, 1f]. By default, the volume of all SVGA playbacks is controlled.
And this method can set a second default parameter: SVGAVideoEntity, which means that only the current SVGA volume is controlled, and the volume of other SVGAs remains unchanged.

```kotlin
// Initialize the audio manager for easy management of audio playback
// If it is not initialized, the audio will be loaded in the original way by default
SVGASoundManager.init()

// Release audio resources
SVGASoundManager.release()

/**
* Set the volume level, entity is null by default
* When entity is null, it controls the volume of all audio loaded through SVGASoundManager, which includes the currently playing audio and subsequent loaded audio
* When entity is not null, only the SVGA audio volume of the instance is controlled, and the others are not affected
* 
* @param volume The value range is [0f, 1f]
* @param entity That is, the instance of SVGAParser callback
*/
SVGASoundManager.setVolume(volume, entity)
```

## Jetpack Compose

The `:library-compose` module is a standalone, pure **Jetpack Compose** implementation of `SVGAPlayer-Android` (no `AndroidView` wrapper and zero dependency on `:library`). It advances frames via `withFrameNanos`, reads frame state strictly in the Draw phase (**zero recomposition per frame**), uses GPU-native bounded `saveLayer(DST_IN)` matte compositing, and bundles ProGuard consumer rules (`consumer-rules.pro`) automatically.

### Install

```groovy
implementation 'io.github.liutangsheng:svgaplayer-compose:1.1.0'
```

```kotlin
implementation("io.github.liutangsheng:svgaplayer-compose:1.1.0")
```

> Or reference the local module in this repository via `implementation(project(":library-compose"))`.

> **Note:** `:library-compose` requires `compileSdk >= 37`, `minSdk >= 23`, and JVM target `11` (`JavaVersion.VERSION_11`).

### Basic Usage

```kotlin
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import com.opensource.svgaplayer.compose.model.SVGACompositionResult
import com.opensource.svgaplayer.compose.model.SVGACompositionSpec
import com.opensource.svgaplayer.compose.ui.SVGAPlayer
import com.opensource.svgaplayer.compose.ui.rememberSVGAComposition

@Composable
fun BasicSVGASample() {
    // Also supports Url(...), File(...), RawRes(...), and Stream(...)
    val spec = remember { SVGACompositionSpec.Asset("MerryChristmas.svga") }
    when (val result = rememberSVGAComposition(spec)) {
        is SVGACompositionResult.Loading -> { /* show loading UI */ }
        is SVGACompositionResult.Error -> { /* handle result.throwable */ }
        is SVGACompositionResult.Success -> {
            SVGAPlayer(
                composition = result.composition,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
                alignment = Alignment.Center,
            )
        }
    }
}
```

### Playback Controls

```kotlin
import com.opensource.svgaplayer.compose.state.rememberSVGAPlayerState
import com.opensource.svgaplayer.compose.utils.SVGAFillMode
import com.opensource.svgaplayer.compose.utils.SVGARange

val playerState = rememberSVGAPlayerState(
    autoPlay = true,
    iterations = 0, // 0 = infinite loop
    fillMode = SVGAFillMode.Forward,
    speed = 1f,
)

// Control playback:
playerState.play(range = SVGARange(location = 0, length = 30), reverse = false)
playerState.pause()
playerState.restart()
playerState.stepToFrame(frame = 10, andPlay = false)
playerState.stepToPercentage(percentage = 0.5f, andPlay = true)
```

### Dynamic Content & Click Areas

```kotlin
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.opensource.svgaplayer.compose.dynamic.rememberSVGADynamicState

val dynamicState = rememberSVGADynamicState {
    setHidden(value = false, forKey = "bg")
    setDynamicImage(imageBitmap = avatarBitmap, forKey = "avatar")
    setDynamicText(
        text = "Compose",
        style = TextStyle(color = Color.Yellow, fontSize = 18.sp, fontWeight = FontWeight.Bold),
        forKey = "99",
    )
    setDynamicDrawer(forKey = "dengziqi") { frameIndex, size ->
        drawCircle(
            color = Color.Cyan.copy(alpha = 0.25f),
            radius = (minOf(size.width, size.height) / 3f) + (frameIndex % 10),
            center = Offset(size.width / 2f, size.height / 2f),
        )
    }
    setClickArea(listOf("99", "dengziqi"))
}

SVGAPlayer(
    composition = composition,
    state = playerState,
    dynamicState = dynamicState,
    onClickArea = { key -> /* handle click on key */ },
)
```

> `setDynamicText` also supports Android `TextPaint`, `StaticLayout`, and `BoringLayout` overloads for smooth migration from `:library`.

### Audio & Lifecycle

```kotlin
import com.opensource.svgaplayer.compose.audio.SVGASoundManager

// Optional: initialize once (e.g. in Application/Activity onCreate)
SVGASoundManager.init()

SVGAPlayer(
    composition = composition,
    muted = false,
    volume = 1f,
    clearsAfterDetached = false, // set true to release composition data on dispose
)
```

See the full interactive demo in [ComposeSVGAPlaygroundActivity.kt](./app/src/main/java/com/example/ponycui_home/svgaplayer/ComposeSVGAPlaygroundActivity.kt).

## Features

Here are many feature samples.

* [Replace an element with Bitmap.](https://github.com/yyued/SVGAPlayer-Android/wiki/Dynamic-Image)
* [Add text above an element.](https://github.com/yyued/SVGAPlayer-Android/wiki/Dynamic-Text)
* [Add static layout text above an element.](https://github.com/yyued/SVGAPlayer-Android/wiki/Dynamic-Text-Layout)
* [Hides an element dynamicaly.](https://github.com/yyued/SVGAPlayer-Android/wiki/Dynamic-Hidden)
* [Use a custom drawer for element.](https://github.com/yyued/SVGAPlayer-Android/wiki/Dynamic-Drawer)

## APIs

Head on over to [https://github.com/yyued/SVGAPlayer-Android/wiki/APIs](https://github.com/yyued/SVGAPlayer-Android/wiki/APIs)

## CHANGELOG

Head on over to [CHANGELOG](./CHANGELOG.md)

## Credits

### Contributors

This project exists thanks to all the people who contribute. [[Contribute](CONTRIBUTING.md)].

<a href="https://github.com/yyued/SVGAPlayer-Android/graphs/contributors"><img src="https://opencollective.com/SVGAPlayer-Android/contributors.svg?width=890&button=false" /></a>

### Backers

Thank you to all our backers! 🙏 [[Become a backer](https://opencollective.com/SVGAPlayer-Android#backer)]

<a href="https://opencollective.com/SVGAPlayer-Android#backers" target="_blank"><img src="https://opencollective.com/SVGAPlayer-Android/backers.svg?width=890"></a>

### Sponsors

Support this project by becoming a sponsor. Your logo will show up here with a link to your website. [[Become a sponsor](https://opencollective.com/SVGAPlayer-Android#sponsor)]

<a href="https://opencollective.com/SVGAPlayer-Android/sponsor/0/website" target="_blank"><img src="https://opencollective.com/SVGAPlayer-Android/sponsor/0/avatar.svg"></a>

