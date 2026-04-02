package com.thrillathon.client.recognition

data class FaceMatchResult(
    val externalImageId: String,  // userId — used for MongoDB ticket lookup
    val faceId: String,
    val confidence: Float
)
