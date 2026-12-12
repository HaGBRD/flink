package de.sash.flink

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AlertPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.DateTimePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSession.PromptDelegate.TextPrompt
import java.util.Calendar
import java.util.Locale

/** Dialoge, die Webseiten öffnen: alert(), confirm(), Auswahllisten, Datei-Upload, Datum. */
class Prompts(private val act: MainActivity) : GeckoSession.PromptDelegate {

    private fun builder() = AlertDialog.Builder(act)

    override fun onAlertPrompt(session: GeckoSession, prompt: AlertPrompt): GeckoResult<PromptResponse>? {
        val r = GeckoResult<PromptResponse>()
        builder().setTitle(prompt.title).setMessage(prompt.message)
            .setPositiveButton("OK", null)
            .setOnDismissListener { r.complete(prompt.dismiss()) }
            .show()
        return r
    }

    override fun onButtonPrompt(session: GeckoSession, prompt: ButtonPrompt): GeckoResult<PromptResponse>? {
        val r = GeckoResult<PromptResponse>()
        var res: PromptResponse? = null
        builder().setTitle(prompt.title).setMessage(prompt.message)
            .setPositiveButton("OK") { _, _ -> res = prompt.confirm(ButtonPrompt.Type.POSITIVE) }
            .setNegativeButton("Abbrechen") { _, _ -> res = prompt.confirm(ButtonPrompt.Type.NEGATIVE) }
            .setOnDismissListener { r.complete(res ?: prompt.dismiss()) }
            .show()
        return r
    }

    override fun onTextPrompt(session: GeckoSession, prompt: TextPrompt): GeckoResult<PromptResponse>? {
        val r = GeckoResult<PromptResponse>()
        var res: PromptResponse? = null
        val input = EditText(act).apply { setText(prompt.defaultValue ?: "") }
        builder().setTitle(prompt.title).setMessage(prompt.message).setView(input)
            .setPositiveButton("OK") { _, _ -> res = prompt.confirm(input.text.toString()) }
            .setNegativeButton("Abbrechen", null)
            .setOnDismissListener { r.complete(res ?: prompt.dismiss()) }
            .show()
        return r
    }

    /** <select>-Auswahllisten */
    override fun onChoicePrompt(session: GeckoSession, prompt: ChoicePrompt): GeckoResult<PromptResponse>? {
        val flat = mutableListOf<ChoicePrompt.Choice>()
        fun walk(arr: Array<ChoicePrompt.Choice>) {
            for (c in arr) {
                val sub = c.items
                if (sub != null) walk(sub) else if (!c.separator && !c.disabled) flat += c
            }
        }
        walk(prompt.choices)
        if (flat.isEmpty()) return GeckoResult.fromValue(prompt.dismiss())

        val labels = flat.map { it.label }.toTypedArray()
        val r = GeckoResult<PromptResponse>()
        var res: PromptResponse? = null
        val b = builder().setTitle(prompt.title)
        if (prompt.type == ChoicePrompt.Type.MULTIPLE) {
            val checked = flat.map { it.selected }.toBooleanArray()
            b.setMultiChoiceItems(labels, checked) { _, i, c -> checked[i] = c }
                .setPositiveButton("OK") { _, _ ->
                    res = prompt.confirm(flat.filterIndexed { i, _ -> checked[i] }.map { it.id }.toTypedArray())
                }
        } else {
            b.setSingleChoiceItems(labels, flat.indexOfFirst { it.selected }) { d, i ->
                res = prompt.confirm(flat[i].id)
                d.dismiss()
            }
        }
        b.setOnDismissListener { r.complete(res ?: prompt.dismiss()) }.show()
        return r
    }

    /** Datei-Upload (<input type="file">) */
    override fun onFilePrompt(session: GeckoSession, prompt: FilePrompt): GeckoResult<PromptResponse>? {
        val r = GeckoResult<PromptResponse>()
        act.pickFile(prompt, r)
        return r
    }

    /** Datum und Uhrzeit (<input type="date|time">) */
    override fun onDateTimePrompt(session: GeckoSession, prompt: DateTimePrompt): GeckoResult<PromptResponse>? {
        val r = GeckoResult<PromptResponse>()
        var res: PromptResponse? = null
        val cal = Calendar.getInstance()
        when (prompt.type) {
            DateTimePrompt.Type.DATE -> {
                prompt.defaultValue?.split("-")?.takeIf { it.size == 3 }?.let {
                    runCatching { cal.set(it[0].toInt(), it[1].toInt() - 1, it[2].toInt()) }
                }
                DatePickerDialog(act, { _, y, m, d ->
                    res = prompt.confirm(String.format(Locale.ROOT, "%04d-%02d-%02d", y, m + 1, d))
                }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).apply {
                    setOnDismissListener { r.complete(res ?: prompt.dismiss()) }
                    show()
                }
            }
            DateTimePrompt.Type.TIME -> {
                prompt.defaultValue?.split(":")?.takeIf { it.size >= 2 }?.let {
                    runCatching { cal.set(Calendar.HOUR_OF_DAY, it[0].toInt()); cal.set(Calendar.MINUTE, it[1].toInt()) }
                }
                TimePickerDialog(act, { _, h, min ->
                    res = prompt.confirm(String.format(Locale.ROOT, "%02d:%02d", h, min))
                }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).apply {
                    setOnDismissListener { r.complete(res ?: prompt.dismiss()) }
                    show()
                }
            }
            else -> return GeckoResult.fromValue(prompt.dismiss())
        }
        return r
    }
}
