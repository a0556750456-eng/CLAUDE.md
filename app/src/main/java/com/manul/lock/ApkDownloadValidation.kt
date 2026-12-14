package com.manul.lock

internal fun validateApkLength(contentLength: Long, assetSize: Long, maxBytes: Long) {
    require(contentLength > 1_000_000 && contentLength <= maxBytes) {
        "APK has a missing or invalid Content-Length"
    }
    require(assetSize <= 0 || assetSize == contentLength) {
        "APK Content-Length does not match the release asset"
    }
}

internal fun validateDownloadedApkLength(downloaded: Long, expected: Long) {
    require(downloaded == expected) { "APK download was incomplete" }
}

internal fun validateApkHeader(header: ByteArray) {
    require(header.contentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04))) {
        "Downloaded file is not an APK ZIP archive"
    }
}
