package com.stepwake.alarm

import androidx.lifecycle.MutableLiveData

/** In-process bridge between AlarmService and RingActivity. All writes happen on the main thread. */
object RingState {
    /** (stepsDone, stepsTarget) */
    val progress = MutableLiveData<Pair<Int, Int>>()
    val finished = MutableLiveData(false)

    @Volatile
    var activityVisible = false
}
