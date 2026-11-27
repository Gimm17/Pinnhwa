package io.github.landwarderer.futon.ai.domain

enum class AiProvider(
	val id: String,
	val defaultBaseUrl: String,
	val defaultModel: String,
	val isOpenAiCompatible: Boolean,
) {
	GEMINI(
		id = "gemini",
		defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
		defaultModel = "gemini-2.5-flash",
		isOpenAiCompatible = false,
	),
	OPENAI(
		id = "openai",
		defaultBaseUrl = "https://api.openai.com/v1",
		defaultModel = "gpt-4o-mini",
		isOpenAiCompatible = true,
	),
	OPENROUTER(
		id = "openrouter",
		defaultBaseUrl = "https://openrouter.ai/api/v1",
		defaultModel = "google/gemini-2.5-flash",
		isOpenAiCompatible = true,
	),
	ANTHROPIC(
		id = "anthropic",
		defaultBaseUrl = "https://api.anthropic.com/v1",
		defaultModel = "claude-3-5-haiku-latest",
		isOpenAiCompatible = false,
	),
	CUSTOM(
		id = "custom",
		defaultBaseUrl = "https://api.openai.com/v1",
		defaultModel = "gpt-4o-mini",
		isOpenAiCompatible = true,
	);

	companion object {
		fun fromId(id: String?): AiProvider {
			return entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: GEMINI
		}
	}
}
