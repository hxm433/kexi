package com.kexi.timetable.data.db.relation

import androidx.room.Embedded
import androidx.room.Relation
import com.kexi.timetable.data.db.entity.CourseEntity
import com.kexi.timetable.data.db.entity.CourseTimeEntity

data class CourseWithTimes(
    @Embedded val course: CourseEntity,
    @Relation(parentColumn = "id", entityColumn = "courseId")
    val times: List<CourseTimeEntity>
)
