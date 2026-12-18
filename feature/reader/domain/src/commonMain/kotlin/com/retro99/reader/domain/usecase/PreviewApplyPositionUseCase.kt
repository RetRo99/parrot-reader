package com.retro99.reader.domain.usecase

import com.retro99.books.domain.BookLengthsRepository
import com.retro99.reader.domain.positions.ApplyDisabledReason
import com.retro99.reader.domain.positions.ApplyPreview
import com.retro99.reader.domain.positions.ApplyWarning
import com.retro99.reader.domain.positions.CopyPositionRow
import com.retro99.reader.domain.translate.TranslationOutcome
import com.retro99.reader.domain.write.CopyWriteGuards
import kotlinx.coroutines.flow.first
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Where "Use this position" would put each other copy (§1.3b). Exact and High targets are
 * ticked. Approximate targets, and targets the collapse guards (7 and 8) would block, are
 * unticked; the latter with a warning. Targets that can't be written are disabled.
 */
@Factory
class PreviewApplyPositionUseCase(
    private val translatePositionUseCase: TranslatePositionUseCase,
    @Provided private val bookLengths: BookLengthsRepository,
) {
    suspend operator fun invoke(
        source: CopyPositionRow,
        rows: List<CopyPositionRow>,
    ): List<ApplyPreview> {
        val sourcePosition = source.position ?: return emptyList()
        val copies = rows.map { row -> row.copy }.distinctBy { it.key }
        val lengths = bookLengths.observeAll().first()
        return rows
            .filter { row -> row.copy.key != source.copy.key }
            .distinctBy { row -> row.copy.key }
            .map { row ->
                val target = row.copy
                val outcome = translatePositionUseCase.outcome(
                    source.copy,
                    sourcePosition,
                    target,
                    copies,
                )
                val translated = (outcome as? TranslationOutcome.Success)?.translated
                val disabledReason = when {
                    outcome is TranslationOutcome.Failure ->
                        ApplyDisabledReason.NoTranslation(outcome.cause)
                    translated == null -> error("Success must carry a translated position")
                    !CopyWriteGuards.isWritable(target, translated.position) ->
                        ApplyDisabledReason.NotSupported
                    else -> null
                }
                val targetProgression = translated?.position?.totalProgression
                val warning = when {
                    CopyWriteGuards.collapsesToStart(
                        sourcePosition.totalProgression,
                        targetProgression,
                    ) -> ApplyWarning.CollapseToStart
                    CopyWriteGuards.collapsesToEnd(
                        sourcePosition.totalProgression,
                        targetProgression,
                        lengths[source.copy.uuid],
                        lengths[target.uuid],
                    ) -> ApplyWarning.CollapseToEnd
                    else -> null
                }
                val enabled = disabledReason == null
                ApplyPreview(
                    target = target,
                    translated = translated,
                    defaultChecked = enabled && warning == null &&
                        translated?.confidence?.isReliable == true,
                    enabled = enabled,
                    warning = warning.takeIf { _ -> enabled },
                    disabledReason = disabledReason,
                )
            }
    }
}
