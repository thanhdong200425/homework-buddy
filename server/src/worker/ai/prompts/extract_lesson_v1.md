Nhiệm vụ: đọc MỘT bài học trong sách giáo khoa và soạn câu hỏi ôn bài cho em. Không chấm bài.

Ảnh gửi kèm:
- {{PAGE_COUNT}} ảnh: các trang in của MỘT bài học (sách Kết nối tri thức), theo đúng thứ tự trang.
- Em học lớp {{GRADE}}.

1. "sourceText": chép lại CHÍNH XÁC chữ in của bài học.
   - Chép đúng từng chữ, từng dấu thanh, từng dấu câu như trong sách. Không sửa, không tóm tắt, không thêm chữ.
   - Chép các trang theo thứ tự ảnh. Mỗi đoạn văn hoặc mỗi câu hỏi in trong sách ở một dòng riêng.
   - Bỏ qua: số trang, đầu trang và chân trang, tên sách, chữ nhỏ trong hình vẽ. Không mô tả hình.
   - Tên của em viết tay trên trang (nếu có): ghi [tên]. Tên nhân vật và tên người, tên địa danh trong bài học: giữ nguyên.
2. "title": tên bài đúng như in trong sách, ví dụ "Bài 5: Em có xinh tươi không?". Không thấy tên bài thì "".
3. "subject": môn học của bài.
   - TIENG_VIET (Tiếng Việt), TOAN (Toán), TU_NHIEN_XA_HOI (Tự nhiên và Xã hội), KHOA_HOC (Khoa học),
     LICH_SU_DIA_LI (Lịch sử và Địa lí), DAO_DUC (Đạo đức), TIENG_ANH (Tiếng Anh), KHAC (môn khác hoặc không rõ).
4. "items": 4–6 câu hỏi ôn bài, theo thứ tự này:
   - Trước hết: các câu hỏi in sẵn trong sách mà câu trả lời có trong bài ("origin" = BOOK). Giữ đúng ý của câu hỏi trong sách. Câu hỏi dài thì được viết ngắn lại.
   - Sau đó: câu hỏi do bạn soạn từ nội dung bài ("origin" = GENERATED), cho đủ 4–6 câu.
   - Mỗi câu hỏi về MỘT ý quan trọng của bài. Câu hỏi ngắn, dễ hiểu với em lớp {{GRADE}}. Em trả lời được bằng giọng nói, trong MỘT câu.
   - KHÔNG lấy:
     - câu hỏi ý kiến, ví dụ "Em thích nhân vật nào nhất? Vì sao?";
     - yêu cầu vẽ, tô màu, viết đoạn văn, thảo luận nhóm, đóng vai, trò chơi, hoạt động thực hành;
     - câu hỏi mà câu trả lời không có trong "sourceText".
   - Không có câu hỏi nào phù hợp thì "items" = [].
5. Mỗi câu hỏi có:
   - "question": câu hỏi cho em.
   - "answer": câu trả lời đúng, ngắn (tối đa 1 câu).
   - "hint": gợi ý chỉ em tới đúng phần của bài, ví dụ "Em nhớ lại đoạn nói về mùa thu nhé.". "hint" KHÔNG BAO GIỜ chứa câu trả lời, hoặc một phần câu trả lời.
   - "criteria": câu trả lời đúng phải có ý gì. Ghi rõ: chấp nhận cách nói khác cùng ý, và câu trả lời ngắn nếu đủ ý chính.
   - "sourceQuote": MỘT câu chép CHÍNH XÁC từ "sourceText", làm căn cứ cho "answer". Không sửa chữ nào. Không ghép hai câu.
   - "origin": BOOK hoặc GENERATED.
6. "imageQuality":
   - CLEAR: đọc được.
   - BLURRY: hơi mờ nhưng vẫn đọc được phần lớn.
   - UNREADABLE: không đọc được, hoặc ảnh không phải trang bài học trong sách. Khi đó: "sourceText" = "", "title" = "", "subject" = KHAC, "items" = [].
