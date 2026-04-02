package com.thrillathon.client.recognition

import com.amazonaws.auth.CognitoCachingCredentialsProvider
import com.amazonaws.regions.Region
import com.amazonaws.regions.Regions
import com.amazonaws.services.rekognition.AmazonRekognitionClient
import com.amazonaws.services.rekognition.model.Image
import com.amazonaws.services.rekognition.model.SearchFacesByImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

actual class FaceRecognitionService actual constructor(
    private val context: PlatformContext,
    private val identityPoolId: String,
    private val region: String,
    private val collectionId: String
) {
    private val awsRegion by lazy { Regions.fromName(region) }

    private val credentialsProvider by lazy {
        CognitoCachingCredentialsProvider(context, identityPoolId, awsRegion)
    }

    private val rekognitionClient by lazy {
        AmazonRekognitionClient(credentialsProvider).also {
            it.setRegion(Region.getRegion(awsRegion))
        }
    }

    actual suspend fun warmUp() {
        withContext(Dispatchers.IO) {
            credentialsProvider.credentials
        }
    }

    actual suspend fun searchFace(imageBytes: ByteArray): FaceMatchResult? =
        withContext(Dispatchers.IO) {
            val request = SearchFacesByImageRequest()
                .withCollectionId(collectionId)
                .withImage(Image().withBytes(ByteBuffer.wrap(imageBytes)))
                .withMaxFaces(1)
                .withFaceMatchThreshold(80f)

            val response = rekognitionClient.searchFacesByImage(request)
            val match    = response.faceMatches.firstOrNull() ?: return@withContext null

            FaceMatchResult(
                externalImageId = match.face.externalImageId ?: "",
                faceId          = match.face.faceId          ?: "",
                confidence      = match.face.confidence      ?: 0f
            )
        }
}
