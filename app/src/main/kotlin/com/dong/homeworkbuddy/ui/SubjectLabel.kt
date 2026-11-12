package com.dong.homeworkbuddy.ui

import com.dong.homeworkbuddy.core.ai.Subject

/** The Vietnamese name of a school subject, as printed on the Kết nối tri thức books. */
fun subjectLabel(subject: Subject): String = when (subject) {
    Subject.TIENG_VIET -> "Tiếng Việt"
    Subject.TOAN -> "Toán"
    Subject.TU_NHIEN_XA_HOI -> "Tự nhiên và Xã hội"
    Subject.KHOA_HOC -> "Khoa học"
    Subject.LICH_SU_DIA_LI -> "Lịch sử và Địa lí"
    Subject.DAO_DUC -> "Đạo đức"
    Subject.TIENG_ANH -> "Tiếng Anh"
    Subject.KHAC -> "Khác"
}
