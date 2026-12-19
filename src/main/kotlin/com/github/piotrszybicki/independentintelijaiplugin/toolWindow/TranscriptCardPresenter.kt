package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredRow
import com.google.gson.JsonArray

internal object TranscriptCardPresenter {
    fun presentQuestion(
        transcript: ChatTranscript,
        entries: MutableList<TranscriptLedger.Entry>,
        question: String,
        answers: List<String>,
        onAnswered: (String) -> Unit,
    ): TranscriptInteractiveCards.QuestionHandle {
        val choices = JsonArray().apply { answers.forEach { add(it) } }.toString()
        val entry = TranscriptLedger.Entry(StoredRow(StoredRow.QUESTION, text = question, details = choices))
        entries += entry
        val questionRow =
            transcript.addQuestion(
                question = question,
                answers = answers,
                onAnswer = { answer ->
                    if (entry in entries) {
                        entry.row = entry.row.copy(summary = answer)
                    }
                    onAnswered(answer)
                },
            )
        return object : TranscriptInteractiveCards.QuestionHandle {
            override fun cancel() {
                questionRow.settle(null)
                if (entry in entries) {
                    entry.row = entry.row.copy(status = StoredRow.CANCELLED)
                }
            }
        }
    }

    fun presentApproval(
        transcript: ChatTranscript,
        entries: MutableList<TranscriptLedger.Entry>,
        request: ApprovalRequest,
        onDecision: (ApprovalDecision) -> Unit,
    ): TranscriptInteractiveCards.ApprovalHandle {
        val summaryHtml = ApprovalRow.formatSummaryHtml(request)
        val entry =
            TranscriptLedger.Entry(
                StoredRow(
                    StoredRow.APPROVAL,
                    name = request.title,
                    text = request.toolName,
                    details = summaryHtml,
                ),
            )
        entries += entry
        val approvalRow =
            transcript.addApproval(
                request = request,
                title = request.title,
                summaryHtml = summaryHtml,
                onDecision = { decision ->
                    if (entry in entries) {
                        val statusTag =
                            when (decision) {
                                is ApprovalDecision.Approved -> "approved"
                                is ApprovalDecision.Denied -> "denied"
                                ApprovalDecision.Cancelled -> StoredRow.CANCELLED
                            }
                        entry.row =
                            entry.row.copy(
                                summary = ApprovalRow.formatDecision(decision),
                                status = statusTag,
                            )
                    }
                    onDecision(decision)
                },
            )
        return object : TranscriptInteractiveCards.ApprovalHandle {
            override fun settle(statusText: String) {
                approvalRow.settle(statusText)
                if (entry in entries) {
                    entry.row = entry.row.copy(summary = statusText, status = StoredRow.CANCELLED)
                }
            }
        }
    }
}
