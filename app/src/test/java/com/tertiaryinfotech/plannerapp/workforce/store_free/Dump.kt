package com.tertiaryinfotech.plannerapp.workforce.store_free

import com.tertiaryinfotech.plannerapp.workforce.engine.RunRecord

/** Everything a run record holds, as one string, to check that no secret ended up in it. */
fun dump(runs: List<RunRecord>): String = runs.joinToString("\n") { it.toString() }
