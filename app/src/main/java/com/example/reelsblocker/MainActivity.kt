package com.example.reelsblocker

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("p", MODE_PRIVATE)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        layout.addView(TextView(this).apply {
            text = "Reels Blocker - versão 8\n\n1. Ativa o serviço \"Reels Blocker\" na acessibilidade.\n" +
                "2. O botão Reels do Instagram fica tapado. Reels recebidos por mensagem continuam a abrir."
            textSize = 16f
        })
        layout.addView(Button(this).apply {
            text = "Abrir definições de acessibilidade"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        layout.addView(CheckBox(this).apply {
            text = "Instagram em modo escuro (cor da tampa)"
            isChecked = prefs.getBoolean("dark", night)
            setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("dark", c).apply() }
        })
        layout.addView(CheckBox(this).apply {
            text = "Só deixar ver o reel enviado (voltar atrás se passar para outro)"
            isChecked = prefs.getBoolean("lock", false)
            setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("lock", c).apply() }
        })
        layout.addView(Button(this).apply {
            text = "Partilhar registo (diagnóstico)"
            setOnClickListener {
                val f = File(filesDir, "log.txt")
                val txt = if (f.exists()) f.readText() else "(vazio)"
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, txt)
                }
                startActivity(Intent.createChooser(i, "Partilhar registo"))
            }
        })
        layout.addView(Button(this).apply {
            text = "Limpar registo"
            setOnClickListener {
                File(filesDir, "log.txt").delete()
                Toast.makeText(this@MainActivity, "Registo limpo", Toast.LENGTH_SHORT).show()
            }
        })
        setContentView(ScrollView(this).apply { addView(layout) })
    }
}
