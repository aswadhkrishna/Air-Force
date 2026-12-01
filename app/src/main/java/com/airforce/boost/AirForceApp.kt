package com.airforce.boost

import android.app.Application
import com.airforce.boost.engine.AirForceRepository
import com.airforce.boost.shell.CommandExecutor

class AirForceApp : Application() {

    lateinit var commandExecutor: CommandExecutor
        private set

    lateinit var repository: AirForceRepository
        private set

    override fun onCreate() {
        super.onCreate()
        commandExecutor = CommandExecutor(this)
        repository = AirForceRepository(this, commandExecutor)
    }
}
