package com.seadanse;

/** Values that make up a submission. */
abstract class GenerationSettings extends Settings {
  final String prompt;
  final String imageAssetId;
  final Long maxCredits;
  final String webhookUrl;
  final String requestId;

  GenerationSettings(GenerationBuilder<?> builder) {
    super(builder);
    prompt = builder.prompt;
    imageAssetId = builder.imageAssetId;
    maxCredits = builder.maxCredits;
    webhookUrl = builder.webhookUrl;
    requestId = builder.requestId;
  }
}
