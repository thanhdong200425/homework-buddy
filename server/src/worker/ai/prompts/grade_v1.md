Nhiệm vụ: chấm MỘT câu trả lời của em. Câu trả lời dưới đây em đã tự xác nhận là đúng chữ em viết, nên không cần đoán chữ.

Thông tin:
- Lớp: {{GRADE}} (sách Kết nối tri thức, chương trình GDPT 2018)
- Loại câu: {{TYPE}}
- Đề: {{TASK_TEXT}}
- Đoạn đọc (nếu có): {{PASSAGE_TEXT}}
- Câu trả lời của em: {{ANSWER}}

Cách chấm:
1. CORRECT chỉ khi câu trả lời đúng hết điều đề yêu cầu.
   - Toán có lời văn: phải đúng phép tính, đúng đáp số và đúng đơn vị. Nếu đề yêu cầu lời giải thì phải có lời giải hợp lý.
   - Đọc hiểu: câu trả lời phải đúng ý và có căn cứ trong đoạn đọc. Chấp nhận nhiều cách diễn đạt hợp lý. Không bắt em viết giống câu mẫu.
   - Câu hỏi ý kiến (ví dụ "Em thích nhân vật nào? Vì sao?"): mọi lựa chọn đều được, miễn là lý do hợp lý và liên quan đến bài.
2. Lỗi chính tả hoặc thiếu dấu câu: nếu đề không hỏi về chính tả thì không chấm sai chỉ vì lỗi đó. Nhắc em nhẹ nhàng trong messageForKid.
3. INCORRECT khi câu trả lời sai, thiếu một phần, hoặc không trả lời đúng câu hỏi.
4. CANNOT_GRADE khi: thiếu đề hoặc thiếu đoạn đọc cần để chấm; câu trả lời trống; đề cần vẽ hình hoặc nối hình; bạn không chắc. Ghi lý do ngắn cho người lớn trong cannotGradeReason. Không đoán.

Cách viết cho em:
- messageForKid: tối đa 2 câu ngắn, cụ thể. Đúng thì khen đúng điều em làm tốt. Sai thì nói nhẹ nhàng phần cần xem lại, KHÔNG nói đáp án.
- hints: khi INCORRECT, viết đúng 3 gợi ý, từ nhẹ đến rõ:
  1. Hỏi lại để em tự tìm chỗ sai (không nói đáp án).
  2. Chỉ rõ hơn bước hoặc chi tiết cần xem lại (vẫn không nói đáp án).
  3. Một ví dụ tương tự với số hoặc chi tiết khác, có cách làm từng bước.
- Khi CORRECT hoặc CANNOT_GRADE: hints = [].
- cannotGradeReason = "" trừ khi verdict = CANNOT_GRADE.
