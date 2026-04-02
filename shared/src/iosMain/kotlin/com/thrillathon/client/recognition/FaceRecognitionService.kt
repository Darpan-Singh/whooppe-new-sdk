package com.thrillathon.client.recognition

import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AWSCore.AWSCognitoCredentialsProvider
import platform.AWSCore.AWSRegionType
import platform.AWSCore.AWSServiceConfiguration
import platform.AWSCore.AWSServiceManager
import platform.AWSRekognition.AWSRekognition
import platform.AWSRekognition.AWSRekognitionFaceMatch
import platform.AWSRekognition.AWSRekognitionImage
import platform.AWSRekognition.AWSRekognitionSearchFacesByImageRequest
import platform.Foundation.NSData
import platform.Foundation.create
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

actual class FaceRecognitionService actual constructor(
    private val context: PlatformContext,
    private val identityPoolId: String,
    private val region: String,
    private val collectionId: String
) {
    private fun regionType(): AWSRegionType = when (region) {
        "us-east-1"      -> AWSRegionType.USEast1
        "us-east-2"      -> AWSRegionType.USEast2
        "us-west-1"      -> AWSRegionType.USWest1
        "us-west-2"      -> AWSRegionType.USWest2
        "ap-south-1"     -> AWSRegionType.APSouth1
        "ap-southeast-1" -> AWSRegionType.APSoutheast1
        "ap-southeast-2" -> AWSRegionType.APSoutheast2
        "ap-northeast-1" -> AWSRegionType.APNortheast1
        "eu-west-1"      -> AWSRegionType.EUWest1
        "eu-central-1"   -> AWSRegionType.EUCentral1
        else             -> AWSRegionType.APSouth1
    }

    private fun configureAws() {
        val credentialsProvider = AWSCognitoCredentialsProvider(
            regionType     = regionType(),
            identityPoolId = identityPoolId
        )
        val config = AWSServiceConfiguration(
            region              = regionType(),
            credentialsProvider = credentialsProvider
        )
        AWSServiceManager.defaultServiceManager().defaultServiceConfiguration = config
    }

    actual suspend fun warmUp(): Unit = suspendCancellableCoroutine { continuation ->
        configureAws()
        val credProvider = AWSCognitoCredentialsProvider(
            regionType     = regionType(),
            identityPoolId = identityPoolId
        )
        credProvider.credentials { _, _ -> continuation.resume(Unit) }
    }

    actual suspend fun searchFace(imageBytes: ByteArray): FaceMatchResult? =
        suspendCancellableCoroutine { continuation ->
            configureAws()

            val awsImage = AWSRekognitionImage().apply { bytes = imageBytes.toNSData() }
            val request  = AWSRekognitionSearchFacesByImageRequest().apply {
                this.collectionId  = this@FaceRecognitionService.collectionId
                image              = awsImage
                maxFaces           = 1
                faceMatchThreshold = 80.0
            }

            AWSRekognition.defaultRekognition().searchFacesByImage(request) { response, error ->
                if (error != null) {
                    continuation.resumeWithException(Exception(error.localizedDescription))
                    return@searchFacesByImage
                }

                val match = response?.faceMatches?.firstOrNull() as? AWSRekognitionFaceMatch
                if (match == null) {
                    continuation.resume(null)
                    return@searchFacesByImage
                }

                continuation.resume(
                    FaceMatchResult(
                        externalImageId = match.face?.externalImageId ?: "",
                        faceId          = match.face?.faceId          ?: "",
                        confidence      = match.face?.confidence?.floatValue ?: 0f
                    )
                )
            }
        }

    private fun ByteArray.toNSData(): NSData =
        usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
        }
}
