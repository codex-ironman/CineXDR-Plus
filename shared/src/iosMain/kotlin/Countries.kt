package com.cinexdr

import platform.Foundation.NSLocale
import platform.Foundation.NSLocaleCountryCode
import platform.Foundation.NSTimeZone
import platform.Foundation.localTimeZone
import platform.Foundation.currentLocale
import platform.Foundation.countryCode

actual fun countryName(code: String, lang: String): String? = NSLocale(localeIdentifier = lang).displayNameForKey(NSLocaleCountryCode, code)

actual fun localeCountry(): String? = NSLocale.currentLocale.countryCode

actual fun deviceZone(): String? = NSTimeZone.localTimeZone.name
