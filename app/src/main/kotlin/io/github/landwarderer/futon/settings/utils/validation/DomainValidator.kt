package io.github.landwarderer.futon.settings.utils.validation

import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.core.parser.SourceDomainOverrides
import io.github.landwarderer.futon.core.util.EditTextValidator

class DomainValidator : EditTextValidator() {

	override fun validate(text: String): ValidationResult {
		val trimmed = text.trim()
		if (trimmed.isEmpty()) {
			return ValidationResult.Success
		}
		return if (!isValidDomain(trimmed)) {
			ValidationResult.Failed(context.getString(R.string.invalid_domain_message))
		} else {
			ValidationResult.Success
		}
	}

	companion object {

		fun isValidDomain(value: String): Boolean = SourceDomainOverrides.isValidDomain(value)
	}
}
