
private fun setupButtons() {

    btnScanGroups.setOnClickListener {
        scanGroups()
    }

    btnCreateGroup.setOnClickListener {
        showCreateGroupDialog()
    }

    btnSetCallsign.setOnClickListener {
        showCallsignDialog()
    }

    btnSendText.setOnClickListener {
        sendText()
    }

    btnSendImage.setOnClickListener {
        chooseImage()
    }

    btnPtt.setOnTouchListener { _, event ->

        when (event.action) {

            MotionEvent.ACTION_DOWN -> {

                if (!hasAudioPermission()) {
                    tvStatus.text = "Microphone permission required"
                    checkAudioPermission()
                    return@setOnTouchListener true
                }

                if (!isPttPressed) {

                    isPttPressed = true
                    btnPtt.text = "SPEAKING..."
                    tvStatus.text = "Starting voice transmission..."

                    try {

                        val intent = Intent(
                            this,
                            WalkieTalkieService::class.java
                        ).apply {
                            action = WalkieTalkieService.ACTION_PTT_DOWN
                        }

                        startService(intent)

                    } catch (e: Exception) {

                        isPttPressed = false
                        btnPtt.text = "HOLD TO TALK"
                        tvStatus.text = "Voice error: ${e.message}"

                        Toast.makeText(
                            this,
                            "PTT error: ${e.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                true
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {

                releasePtt()
                true
            }

            else -> true
        }
    }
}
