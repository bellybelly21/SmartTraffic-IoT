package com.example.smarttraffic

import android.content.Intent
import android.os.Bundle
import android.util.Patterns
import android.view.View
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.auth.FirebaseAuth

class LoginActivity : AppCompatActivity() {

    private val auth by lazy { FirebaseAuth.getInstance() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Si ya existe sesión activa, redirigir directamente al Dashboard
        if (auth.currentUser != null) {
            goToDashboard()
            return
        }

        setContentView(R.layout.activity_login)

        val tilCorreo = findViewById<TextInputLayout>(R.id.tilCorreo)
        val tilClave = findViewById<TextInputLayout>(R.id.tilClave)
        val etCorreo = findViewById<TextInputEditText>(R.id.etCorreo)
        val etClave = findViewById<TextInputEditText>(R.id.etClave)
        val btnEntrar = findViewById<MaterialButton>(R.id.btnEntrar)
        val pbLogin = findViewById<ProgressBar>(R.id.pbLogin)

        btnEntrar.setOnClickListener {
            val email = etCorreo.text?.toString()?.trim().orEmpty()
            val pass = etClave.text?.toString().orEmpty()

            tilCorreo.error = null
            tilClave.error = null

            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                tilCorreo.error = "Ingrese un correo válido"
                return@setOnClickListener
            }
            if (pass.length < 6) {
                tilClave.error = "La contraseña debe tener al menos 6 caracteres"
                return@setOnClickListener
            }

            setLoading(true, btnEntrar, pbLogin)
            auth.signInWithEmailAndPassword(email, pass)
                .addOnSuccessListener {
                    goToDashboard()
                }
                .addOnFailureListener {
                    setLoading(false, btnEntrar, pbLogin)
                    // Mensaje genérico para evitar enumeración de usuarios (ISO/IEC 27400 - Criterio 3.1.4.27)
                    Toast.makeText(
                        this,
                        "Acceso rechazado. Verifique sus credenciales o su conexión a Internet.",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }
    }

    private fun setLoading(loading: Boolean, btn: MaterialButton, pb: ProgressBar) {
        btn.isEnabled = !loading
        btn.text = if (loading) "" else "Iniciar Sesión"
        pb.visibility = if (loading) View.VISIBLE else View.GONE
    }

    private fun goToDashboard() {
        startActivity(Intent(this, ControlActivity::class.java))
        finish()
    }
}
