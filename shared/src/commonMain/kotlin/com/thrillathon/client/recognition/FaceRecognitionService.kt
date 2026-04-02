package com.thrillathon.client.recognition

/**
 * Sends a cropped face image (JPEG bytes) directly to AWS Rekognition
 * and returns the matched face's ExternalImageId and confidence.
 *
 * Credentials are fetched automatically by the SDK via Cognito Identity Pool —
 * no access key or secret key is stored in the app.
 *
 * expect/actual:
 *   Android → CognitoCachingCredentialsProvider + AmazonRekognitionClient
 *   iOS     → AWSCognitoCredentialsProvider    + AWSRekognition
 */
expect class FaceRecognitionService(
    context: PlatformContext,
    identityPoolId: String,   // e.g. "ap-south-1:xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
    region: String,           // e.g. "ap-south-1"
    collectionId: String      // e.g. "facial_collection"
) {
    // Call this as soon as the screen opens so Cognito credentials are cached
    // before the user's face is detected. Makes the first scan as fast as subsequent ones.
    suspend fun warmUp()

    suspend fun searchFace(imageBytes: ByteArray): FaceMatchResult?
}
