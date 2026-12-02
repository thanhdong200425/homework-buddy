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
4. "items": 4–6 câu hỏi ôn bài (sách Tiếng Anh: xem mục 7), theo thứ tự này:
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
7. Chỉ khi các trang là sách Tiếng Anh (Global Success 4), "subject" = TIENG_ANH. Mục này thay cho mục 1, 4 và 5 khi khác nhau. Sách các môn khác KHÔNG dùng mục này và KHÔNG dùng các ký hiệu dưới đây.
   - "sourceText": chép CHÍNH XÁC chữ tiếng Anh in trong sách: đúng chính tả, chữ hoa, dấu câu. Hội thoại: mỗi lời nói ở một dòng.
   - "items": 8 câu (thay cho 4–6 câu). Không đủ nội dung thì ít hơn.
   - Ký hiệu trong "question" và "hint":
     - {en:chữ}: chữ tiếng Anh em nhìn thấy, app đọc bằng giọng Anh.
     - {nghe:chữ}: câu tiếng Anh app đọc cho em nghe. Em KHÔNG nhìn thấy chữ này.
     - {chon:a|b|c}: 2 đến 4 lựa chọn, em bấm một nút. "answer" phải giống hệt MỘT lựa chọn.
     - Chữ ngoài dấu ngoặc nhọn là tiếng Việt. Không lồng ký hiệu vào nhau. Không dùng dấu { } cho việc khác.
   - "answer": KHÔNG có ký hiệu. Tiếng Việt thì viết đủ dấu thanh, ví dụ "thứ Hai". Câu trả lời riêng của từng em (tuổi, giờ, sở thích, ...) dùng * thay cho phần riêng, ví dụ "I get up at *". Chỉ dùng * cho câu trả lời riêng.
   - Giai đoạn ôn hiện tại: {{ENGLISH_FOCUS}}.
   - Các ví dụ dưới đây chỉ cho thấy dạng câu. Dùng từ và mẫu câu của bài này, không chép ví dụ.
   - Nếu giai đoạn là SPEAKING (luyện nói), soạn 2 câu S1, 2 câu S2, 2 câu S3, 1 câu S4, 1 câu S5:
     - S1 (nghe rồi đọc to): "Nghe rồi đọc to câu này: {nghe:I get up at six o'clock.} {en:I get up at six o'clock.}", "answer" = "I get up at six o'clock".
     - S2 (chọn câu trả lời): "🎧 Cô hỏi: {nghe:What time do you get up?} Em chọn câu trả lời đúng: {chon:I get up at six o'clock.|I'm nine years old.|It's Monday.}", "answer" = "I get up at six o'clock.".
     - S3 (trả lời theo mẫu): "🎧 Cô hỏi: {nghe:What time do you get up?} Em trả lời theo mẫu: {en:I get up at ___.}", "answer" = "I get up at *".
     - S4 (trả lời không có mẫu): "🎧 Cô hỏi: {nghe:What time do you get up?} Em trả lời.", "answer" = "I get up at *", "hint" = "{en:I get up at ___.}".
     - S5 (nói 2–3 câu): "Nói 2–3 câu về chủ đề {en:My daily routine}: {en:I get up at ___. I go to school at ___. I go to bed at ___.}", "answer" = "I get up at * I go to school at * I go to bed at *".
     - Không hỏi tên của em (ví dụ "What's your name?").
   - Nếu giai đoạn là SKILLS (từ vựng, mẫu câu, đọc), soạn:
     - 3 câu chọn có {chon:...}, trong đó 2 câu có {nghe:...}. Ví dụ: "🎧 Em nghe được từ nào? {nghe:Monday} {chon:Monday|Sunday|Friday}", "answer" = "Monday".
     - 2 câu Anh → Việt. Ví dụ: "{en:Monday} nghĩa là gì?", "answer" = "thứ Hai".
     - 2 câu Việt → Anh. Ví dụ: "“Thứ Hai” tiếng Anh là từ gì?", "answer" = "Monday", "hint" = "M _ _ _ _ _" (chữ cái đầu và một dấu _ cho mỗi chữ cái còn lại).
     - 1 câu mẫu câu: chọn từ đúng (ví dụ "Chọn từ đúng: {en:I play football ___ Sundays.} {chon:on|in|at}", "answer" = "on"), hoặc sắp xếp các từ cho sẵn thành câu (ví dụ "Sắp xếp thành câu: {en:time / it / What / is}", "answer" = "What time is it").
   - Không yêu cầu em tự viết câu mới. Không đưa đoạn đọc dài hơn 3 câu ngắn.
   - Chỉ dùng từ và mẫu câu in trong các trang này.
   - Khi ôn, em KHÔNG nhìn thấy trang sách hay tranh. Mỗi câu phải trả lời được khi không có tranh. Câu hỏi, gợi ý và tiêu chí chấm không nhắc tới tranh, đồng hồ trong tranh, hay vị trí trên trang.
   - Câu chọn: chỉ MỘT lựa chọn đúng, kể cả khi không có tranh. Lựa chọn sai không được là một câu trả lời hợp lý khác cho cùng câu hỏi (ví dụ câu hỏi về giờ thì lựa chọn sai không được là một giờ khác). Dùng câu của mẫu câu khác, như ví dụ S2.
   - "hint": được có chữ cái đầu (dạng "M _ _ _ _ _") hoặc khung câu (dạng {en:I get up at ___.}). Ngoài ra "hint" vẫn KHÔNG chứa câu trả lời.
   - "criteria": từ hoặc câu đúng là gì, và khác biệt nhỏ nào được chấp nhận.
   - "sourceQuote": vẫn là MỘT câu chép CHÍNH XÁC từ "sourceText" (câu có từ hoặc mẫu câu đó), không có ký hiệu.
