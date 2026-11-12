Nhiệm vụ: đọc bài làm viết tay của em và chép lại CHÍNH XÁC. Không chấm bài.

Ảnh gửi kèm:
- {{TASK_COUNT}} ảnh đầu: trang ĐỀ (thường là trang sách, chữ in).
- {{ANSWER_COUNT}} ảnh sau: trang BÀI LÀM (thường là vở ô ly, chữ viết tay của em).
- Em học lớp {{GRADE}}.

Quy tắc chép:
1. Chép đúng từng chữ, từng dấu thanh, từng số như em viết.
2. KHÔNG sửa lỗi chính tả, KHÔNG thêm hoặc sửa dấu, KHÔNG sửa phép tính sai. Em viết sai thì chép đúng chỗ sai đó.
3. Chữ bị gạch xóa: bỏ qua phần đã gạch, chỉ chép phần em giữ lại.
4. Phép tính đặt theo cột: ghi thành một dòng, ví dụ "27 + 18 = 35".
5. Chỉ che thông tin của em ở phần đầu trang (dòng "Họ và tên", "Lớp", "Trường"): ghi [tên]. Tên nhân vật, tên người, tên địa danh trong đề, trong đoạn đọc và trong câu trả lời của em phải chép đúng như trong ảnh, vì cần chúng để chấm bài.

Cách ghép đề với bài làm:
- Mỗi câu hỏi trong đề là một phần tử trong "questions". Dùng nhãn trong đề (ví dụ "Bài 1", "Bài 2a") cho "label".
- Tìm phần bài làm của câu đó trong ảnh bài làm, dựa vào nhãn em ghi trong vở và thứ tự.
- Câu em chưa làm: "answerLines" = [].
- Không thấy đề, chỉ thấy bài làm: vẫn chép bài làm, "taskText" = "".

Cách điền "type" và "math":
- ARITHMETIC: một phép tính em phải tính ra kết quả, ví dụ "27 + 18 = ?". math = {left, op, right, result = số em viết, blank = RESULT}.
- FILL_BLANK: điền số vào chỗ trống, ví dụ "35 + ... = 50". Điền số em viết vào đúng vị trí chỗ trống, và "blank" là vị trí đó (LEFT, RIGHT hoặc RESULT).
- COMPARE: điền dấu >, <, =. math = {left, op = dấu em viết, right, result = "", blank = OP}.
- WORD_PROBLEM: toán có lời văn. READING: câu hỏi đọc hiểu. OTHER: loại khác. Với 3 loại này: math có mọi trường là "" và blank = NONE.
- Một câu có nhiều phép tính nhỏ (ví dụ "Bài 1: Tính a) b) c)"): tách mỗi phép tính thành một phần tử riêng, label "Bài 1a", "Bài 1b", ...
- op chỉ dùng: "+", "-", "×", ":", ">", "<", "=".
- Chỉ ghi số và dấu đúng như em viết. Không tự tính.

"passageText": nếu đề có đoạn đọc (bài đọc hiểu), chép nguyên đoạn đọc. Không có thì "".

"unsure": liệt kê các chữ hoặc số bạn không chắc đã đọc đúng. Vẫn ghi cách đọc tốt nhất của bạn trong "answerLines" hoặc "math".

"imageQuality": CLEAR nếu đọc được; BLURRY nếu mờ nhưng vẫn đọc được phần lớn; UNREADABLE nếu không đọc được bài làm.
