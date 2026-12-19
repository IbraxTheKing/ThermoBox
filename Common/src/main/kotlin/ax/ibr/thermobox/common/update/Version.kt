package ax.ibr.thermobox.common.update

/**
 * ThermoBox version number: `YY.M.PATCH` (`27.1.0`, `26.12.3`), possibly followed by a
 * pre-release (`-nightly.N`, `-alpha.N`, `-beta.N`, `-rc.N`). The month has no leading zero
 * since 27.1; the older `27.01.0` is still read (the same version). Without a patch, `27.1` and
 * `27.1-alpha.1` are `27.1.0` and `27.1.0-alpha.1`. The `-nightly-N` form of the nightly tags is
 * accepted, as is a `v` prefix.
 *
 * `-lts` marks a long-term support version (`26.10.8-lts`, branch `release/26.10`): a stable
 * version, not a pre-release, of its own channel. A server on an LTS is only updated to another,
 * newer LTS; the others may go to any LTS.
 *
 * Two versions are equal when their numbers are (`27.01.0`, `27.1.0` and `27.1`); [tag] keeps the
 * original spelling, the GitHub tag's.
 */
class Version private constructor(
    val tag: String,
    val year: Int,
    val month: Int,
    val patch: Int,
    /** nightly, beta, rc, lts…; null for a stable version. */
    val prerelease: String?,
    val prereleaseNumber: Int,
) : Comparable<Version> {

    /** Long-term support (`-lts`). */
    val isLts: Boolean get() = prerelease == LTS

    /** A test version (nightly, beta, rc…); an LTS is not one. */
    val isPrerelease: Boolean get() = prerelease != null && !isLts

    /** Release channel: stable, lts, nightly, beta, rc… */
    val channel: String get() = prerelease ?: "stable"

    /** Monthly series, "26.10", "27.1": the versions of one series are compatible with each other. */
    val series: String get() = "$year.$month"

    /** Months since year 0, to count the skipped series. */
    val seriesRank: Int get() = year * 12 + month

    fun sameSeries(other: Version): Boolean = year == other.year && month == other.month

    /**
     * Type of the update that leads from [installed] to this version: a patch within the same
     * series, a feature update otherwise. An installation of unknown version (development build)
     * can't guarantee anything: the update is then handled as a feature update.
     */
    fun typeFrom(installed: Version?): UpdateType =
        if (installed != null && sameSeries(installed)) UpdateType.PATCH else UpdateType.FEATURE

    override fun compareTo(other: Version): Int {
        compareValues(year, other.year).let { if (it != 0) return it }
        compareValues(month, other.month).let { if (it != 0) return it }
        compareValues(patch, other.patch).let { if (it != 0) return it }
        // A stable version (an LTS too) comes after all of its pre-releases.
        if (!isPrerelease || !other.isPrerelease) {
            compareValues(!isPrerelease, !other.isPrerelease).let { if (it != 0) return it }
            // The same number in both: the LTS after the plain one
            return compareValues(isLts, other.isLts)
        }
        // Both pre-releases: neither suffix is null
        val mine = prerelease!!
        val theirs = other.prerelease!!
        compareValues(rank(mine), rank(theirs)).let { if (it != 0) return it }
        compareValues(mine, theirs).let { if (it != 0) return it }
        return compareValues(prereleaseNumber, other.prereleaseNumber)
    }

    override fun equals(other: Any?): Boolean = other is Version && compareTo(other) == 0

    override fun hashCode(): Int = listOf(year, month, patch, prerelease, prereleaseNumber).hashCode()

    override fun toString(): String = tag

    companion object {
        /** The suffix of the long-term support versions. */
        const val LTS = "lts"

        // Digits, dots, letters and dashes only: a parsed tag is also safe as a directory name.
        private val FORMAT = Regex("""v?(\d{1,3})\.(\d{1,2})(?:\.(\d{1,4}))?(?:-([a-z]{1,20})[.-]?(\d{1,6})?)?""", RegexOption.IGNORE_CASE)

        private fun rank(prerelease: String): Int = when (prerelease) {
            "nightly" -> 0
            "alpha" -> 1
            "beta" -> 2
            "rc" -> 3
            else -> 1
        }

        /** null if [text] is not a ThermoBox version number. */
        fun parse(text: String?): Version? {
            val t = text?.trim() ?: return null
            val m = FORMAT.matchEntire(t) ?: return null
            val (a, mo, p, pre, n) = m.destructured
            if (mo.toInt() !in 1..12) return null
            return Version(t.removePrefix("v").removePrefix("V"), a.toInt(), mo.toInt(), p.toIntOrNull() ?: 0,
                pre.lowercase().ifEmpty { null }, n.toIntOrNull() ?: 0)
        }
    }
}
