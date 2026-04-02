package com.thrillathon.client.recognition

/**
 * expect/actual wrapper so the shared module can accept
 * an Android Context or an iOS equivalent without exposing
 * platform types in commonMain.
 *
 * Android actual → typealias to android.content.Context
 * iOS actual     → empty wrapper class (AWS iOS SDK needs no context)
 */
expect class PlatformContext
