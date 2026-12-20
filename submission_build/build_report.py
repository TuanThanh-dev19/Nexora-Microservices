from pathlib import Path
from docx import Document
from docx.enum.table import WD_TABLE_ALIGNMENT, WD_CELL_VERTICAL_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor

ROOT = Path('D:/FA2026/SBA301/campusfix')
OUT = ROOT / 'submission_cp1_cp2_PhanTuanThanh' / 'Thong_tin_de_tai_tien_do.docx'
GH = 'https://github.com/TuanThanh-dev19/Nexora'
SHEET = 'https://docs.google.com/spreadsheets/d/15AJcAfaJRjbjWaa99LC5S-Sq339IYSZLbFSf6-FMgfQ/edit?gid=1201240531#gid=1201240531'
VIDEO = 'https://drive.google.com/file/d/17K9CerD6EWSwe42xttFUUJDpld3oIfCN/view?usp=drive_link'
COMMITS = {
    '9368bfe': '9368bfed1282e7d1973a30b26c1a2978ff1b417d',
    'd69667f': 'd69667f18370719066b6a657dc84eadc746f9928',
    '0c0d2ef': '0c0d2ef83feb1ff7479197b775a0c62d811df124',
    '45aee8d': '45aee8d9e386dcfa490b3fc6c726e5768a4faa29',
    'ee11d14': 'ee11d141fad2bf2c52a5b6340039550f1ffce15f',
    '1d4d54d': '1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f',
}

doc = Document()
sec = doc.sections[0]
sec.page_width = Cm(21)
sec.page_height = Cm(29.7)
sec.top_margin = Cm(2)
sec.bottom_margin = Cm(2)
sec.left_margin = Cm(2.5)
sec.right_margin = Cm(2.5)
sec.header_distance = Cm(0.9)
sec.footer_distance = Cm(0.9)

styles = doc.styles
styles['Normal'].font.name = 'Arial'
styles['Normal'].font.size = Pt(10.5)
styles['Normal'].font.color.rgb = RGBColor(0, 0, 0)
styles['Normal'].paragraph_format.space_after = Pt(6)
styles['Normal'].paragraph_format.line_spacing = 1.15
for name, size, before, after in [('Title',16,0,10),('Heading 1',12,12,5),('Heading 2',11,8,4)]:
    style = styles[name]
    style.font.name = 'Arial'
    style.font.size = Pt(size)
    style.font.bold = name != 'Title'
    style.font.color.rgb = RGBColor(0,0,0)
    style.paragraph_format.space_before = Pt(before)
    style.paragraph_format.space_after = Pt(after)
styles['Subtitle'].font.name = 'Arial'
styles['Subtitle'].font.size = Pt(10)
styles['Subtitle'].font.italic = False
styles['Subtitle'].font.color.rgb = RGBColor(0,0,0)
title_ppr = styles['Title']._element.get_or_add_pPr()
for border in title_ppr.findall(qn('w:pBdr')):
    title_ppr.remove(border)

def shade(cell, fill):
    tcPr = cell._tc.get_or_add_tcPr()
    shd = OxmlElement('w:shd')
    shd.set(qn('w:fill'), fill)
    tcPr.append(shd)

def link(paragraph, label, url):
    from docx.opc.constants import RELATIONSHIP_TYPE
    part = paragraph.part
    rid = part.relate_to(url, RELATIONSHIP_TYPE.HYPERLINK, is_external=True)
    h = OxmlElement('w:hyperlink')
    h.set(qn('r:id'), rid)
    run = OxmlElement('w:r')
    props = OxmlElement('w:rPr')
    color = OxmlElement('w:color'); color.set(qn('w:val'),'165D8B')
    props.append(color)
    under = OxmlElement('w:u'); under.set(qn('w:val'),'single')
    props.append(under)
    run.append(props)
    text = OxmlElement('w:t'); text.text = label
    run.append(text); h.append(run); paragraph._p.append(h)

def cell_text(cell, text, bold=False):
    cell.text = ''
    p = cell.paragraphs[0]
    p.paragraph_format.space_after = Pt(2)
    r = p.add_run(text)
    r.bold = bold
    r.font.size = Pt(9.5)
    cell.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.CENTER

def add_table(headers, rows, widths=None):
    t = doc.add_table(rows=1, cols=len(headers))
    t.alignment = WD_TABLE_ALIGNMENT.CENTER
    t.style = 'Table Grid'
    for i, name in enumerate(headers):
        cell_text(t.rows[0].cells[i], name, True)
        shade(t.rows[0].cells[i], 'DCEAF3')
    for idx,row in enumerate(rows):
        cells = t.add_row().cells
        for i,val in enumerate(row):
            cell_text(cells[i],str(val))
            if idx % 2: shade(cells[i],'F5F8FA')
    if widths:
        for row in t.rows:
            for i,w in enumerate(widths): row.cells[i].width = Cm(w)
    return t

title = doc.add_paragraph(style='Title')
title.add_run('Thông tin đề tài và tiến độ Checkpoint 1 và 2')
p = doc.add_paragraph()
p.add_run('Nexora - Hệ thống báo cáo sự cố và điều phối bảo trì trong khuôn viên trường').bold = True
p = doc.add_paragraph('Group 2, SE1910 | SBA301 Integrate Single Page Application with Spring Boot | Cập nhật 12/11/2026')
p.style = 'Subtitle'
doc.add_paragraph('Tài liệu này tóm tắt bài toán, phạm vi cá nhân của Phan Tuấn Thành, tiến độ Sprint 1–2 và bằng chứng Git để phục vụ phần trình bày checkpoint. Kết luận chính: bảy task được giao có thể truy vết từ backlog đến commit và source; các task nền tảng được mô tả đúng phạm vi, không suy thành toàn bộ Use Case đã hoàn tất.')

doc.add_heading('Bối cảnh và mục tiêu',1)
doc.add_paragraph('Thông tin hỏng hóc cơ sở vật chất thường nằm ở nhiều kênh, khiến người báo khó theo dõi và bộ phận vận hành khó xác định ai đang xử lý. Nexora gom mỗi sự cố thành một Ticket có người báo, địa điểm, loại sự cố, trạng thái, người xử lý và lịch sử. Luồng đích của nhóm là tiếp nhận, phân công, thực hiện, ghi kết quả và xác nhận đóng Ticket.')
doc.add_paragraph('Trong bộ này, Checkpoint 1 trình bày bốn task Sprint 1 về kế hoạch, ownership, model và contract. Checkpoint 2 trình bày ba task Sprint 2 bằng code thật, truy vết Git và luồng xử lý. Hai checkpoint không yêu cầu demo ứng dụng theo Student Preparation Guide.')

doc.add_heading('Thành viên và phạm vi nhóm',1)
add_table(['Thành viên','GitHub','Vai trò trong bộ minh chứng'],[
    ('Phan Tuấn Thành','TuanThanh-dev19','Trình bày cá nhân; 7 task Sprint 1–2'),
    ('Trần Phan Nhật Huy','Huytran2903','Thành viên nhóm'),
    ('Lâm Thoại Thanh','thoaithanh-web','Thành viên nhóm'),
    ('Tô Phi Oanh','OanhPhiTo','Thành viên nhóm'),
    ('Trần Quốc Thái','tranthaigin','Thành viên nhóm'),
],[5.1,4.0,7.0])

doc.add_heading('Giải pháp và kiến trúc liên quan',1)
doc.add_paragraph('Frontend là React/Vite; backend là Java 21/Spring Boot; SQL Server lưu dữ liệu nghiệp vụ có quan hệ; MongoDB dùng cho document phụ trợ. Ở phạm vi Sprint 1–2 của Thành, JPA entity/repository tạo nền tảng, workflow contract nêu điều kiện chuyển trạng thái, service đọc Ticket ghép phân quyền với filter trước khi truy vấn, DTO trả dữ liệu cần thiết cho hai trang Ticket List và Ticket Detail. Version của Ticket hỗ trợ kiểm soát ghi đồng thời; formVersion gắn trên Ticket để đọc lại dữ liệu theo phiên bản đã dùng.')

doc.add_heading('Số Use Case và commit theo Sprint',1)
doc.add_paragraph('Sprint 1: 4 task #9, #11, #13, #14; 8 UC liên quan gồm UC03, UC04, UC05, UC08, UC18, UC22, UC23, UC36. Ba commit code chính là 9368bfe (cho #9 và #11), d69667f (#13) và 0c0d2ef (#14). Phạm vi chủ yếu là entity, vocabulary và workflow contract.')
doc.add_paragraph('Sprint 2: 3 task #33, #34, #35; 5 UC liên quan gồm UC18, UC19, UC20, UC21, UC39. Ba commit code chính là 45aee8d, ee11d14 và 1d4d54d. UC19–21 có luồng đọc API/UI; UC18 và UC39 nhận persistence hỗ trợ.')
doc.add_paragraph('Hai Sprint có 12 UC khác nhau vì UC18 xuất hiện ở cả hai. Đây là số UC liên quan đến phần code cá nhân, không phải số UC cá nhân đã hoàn thành toàn bộ.')

doc.add_heading('Tiến độ cá nhân theo backlog',1)
doc.add_paragraph('Bảng dưới dùng hạn kế hoạch trong Product Backlog và ngày commit đầu có code trong Git. “Done” là trạng thái backlog khi đối chiếu; commit date không phải ngày nghiệm thu cuối của issue.')
taskrows = [
    ('CP1 / #9','UC03, UC04','25/09 → 26/09','User/Role persistence','9368bfe'),
    ('CP1 / #11','UC18, UC23','26/09 → 26/09','Canonical vocabulary','9368bfe'),
    ('CP1 / #13','UC22, UC23, UC36','29/09 → 26/09','Ticket workflow contract','d69667f'),
    ('CP1 / #14','UC05, UC08','29/09 → 28/09','Technician persistence','0c0d2ef'),
    ('CP2 / #33','UC18, UC20','05/10 → 03/10','Ticket core persistence','45aee8d'),
    ('CP2 / #34','UC21, UC39','07/10 → 05/10','Values/history/attachment','ee11d14'),
    ('CP2 / #35','UC19, UC20, UC21','09/10 → 07/10','List/detail API và UI','1d4d54d'),
]
t = add_table(['Mốc / issue','UC liên quan','Hạn → commit','Phần việc','Commit'],taskrows,[2.7,3.3,3.0,5.0,2.1])
for row,data in zip(t.rows[1:],taskrows):
    issue = int(data[0].split('#')[1])
    c = row.cells[0]; c.text=''; link(c.paragraphs[0],data[0],f'{GH}/issues/{issue}')
    c = row.cells[4]; c.text=''; link(c.paragraphs[0],data[4],f'{GH}/commit/{COMMITS[data[4]]}')
doc.add_paragraph('Task #9 có commit code đầu sau hạn một ngày. Ba task Sprint 2 có commit đầu trước hạn. Bảng không ghi blocker vì nguồn backlog và commit không cung cấp blocker đã xác minh cho bảy task này; không tự suy diễn lý do trễ. Toàn bộ bảng chỉ gồm Sprint 1 và Sprint 2.')

doc.add_heading('Ownership và hai màn hình nghiệp vụ',1)
doc.add_paragraph('Phan Tuấn Thành trực tiếp làm persistence User/Role, vocabulary, workflow contract, workforce persistence, Ticket core/supporting persistence và read API/UI theo các commit trên. Ticket List và Ticket Detail trong commit #35 là hai màn hình nghiệp vụ thực chất: List có filter, phân trang và phạm vi xem; Detail đọc phiên bản form, giá trị, history và attachment metadata. API auth/admin, create Ticket, nội dung bytes attachment và backend resolve do các task/thành viên khác thực hiện; không quy toàn bộ module cho một người.')

doc.add_heading('Luồng xử lý cần giải thích khi phỏng vấn',1)
doc.add_paragraph('Với UC19–21, người dùng mở /tickets hoặc /tickets/{id}. React giữ filter/page trong URL và gọi API. TicketListQuery.from chặn tham số, page, size, sort không hợp lệ. TicketSpecifications.visibleTo tạo phạm vi theo role; filters được AND với phạm vi quyền. TicketReadService truy vấn SQL trước khi phân trang và map DTO. Với detail, service tìm Ticket theo cả id lẫn quyền, rồi đọc field/option theo formVersion đã lưu, dynamic values, status history và attachment metadata. Khi không có quyền hoặc Ticket không tồn tại, API trả lỗi unavailable thay vì lộ dữ liệu.')
doc.add_paragraph('Workflow contract có requireTransition để chặn action không hợp lệ từ trạng thái hiện tại; trong Sprint 1 đây là contract, chưa phải endpoint. TicketFieldValue kiểm tra field thuộc cùng formVersion với Ticket. Nếu bổ sung filter, phải sửa đồng bộ URL state, query allowlist, specification, test và tài liệu. Nếu đổi form đã publish, Ticket cũ vẫn phải đọc theo phiên bản đã lưu.')

doc.add_heading('Kiểm chứng và giới hạn',1)
doc.add_paragraph('Có test trong các commit Sprint 1–2, ví dụ UserPersistenceSqlServerIntegrationTest, TechnicianPersistenceSqlServerIntegrationTest, TicketRepositoryTest, TicketReadServiceTest và TicketReadApiIntegrationTest. Tài liệu này đối chiếu file và lịch sử Git, không khẳng định vừa chạy lại toàn bộ suite hoặc đã nghiệm thu mọi acceptance criterion. Tại commit Sprint 2, query filter gồm status, priority và locationId. Các file source không có author/issue header; khi quay hãy chỉ issue và author/date trong commit GitHub để chứng minh ownership.')

footer = sec.footer.paragraphs[0]
footer.alignment = WD_ALIGN_PARAGRAPH.CENTER
footer.add_run('Nexora | Checkpoint 1 và 2 | ')
fld = OxmlElement('w:fldSimple'); fld.set(qn('w:instr'),'PAGE')
footer._p.append(fld)

OUT.parent.mkdir(parents=True,exist_ok=True)
doc.save(OUT)
print(OUT)
