import fs from 'node:fs/promises';
import path from 'node:path';
import { Workbook, SpreadsheetFile } from '@oai/artifact-tool';

const root = 'D:/FA2026/SBA301/campusfix';
const outDir = path.join(root, 'submission_cp1_cp2_PhanTuanThanh');
const previewDir = path.join(root, 'submission_build', 'preview');
const base = 'https://github.com/TuanThanh-dev19/Nexora';
const source = 'https://docs.google.com/spreadsheets/d/15AJcAfaJRjbjWaa99LC5S-Sq339IYSZLbFSf6-FMgfQ/edit?gid=1201240531#gid=1201240531';

const rows = [
  ['CP1',1,1,'#9 / NEX-003','UC03; UC04','Persistence nền tảng User và Role','Phan Tuấn Thành','25/09/2026','26/09/2026','Done','feature/9-identity-persistence',9,'9368bfed1282e7d1973a30b26c1a2978ff1b417d','backend/src/main/java/com/nexora/user/entity/AppUser.java','Nền tảng; API quản trị do người khác làm'],
  ['CP1',1,3,'#11 / NEX-005','UC18; UC23','Canonical Domain Vocabulary','Phan Tuấn Thành','26/09/2026','26/09/2026','Done','feature/11-canonical-domain-vocabulary',11,'9368bfed1282e7d1973a30b26c1a2978ff1b417d','backend/src/main/java/com/nexora/ticket/entity/TicketStatus.java','Đồng bộ enum; không phải API Submit/Assign'],
  ['CP1',1,5,'#13 / NEX-007','UC22; UC23; UC36','Contract cho Ticket Workflow Transition','Phan Tuấn Thành','29/09/2026','26/09/2026','Done','feature/13-ticket-workflow-contract',13,'d69667f18370719066b6a657dc84eadc746f9928','backend/src/main/java/com/nexora/ticket/workflow/TicketWorkflowContract.java','Contract metadata; chưa phải endpoint action'],
  ['CP1',1,6,'#14 / NEX-008','UC05; UC08','Persistence Technician Workforce','Phan Tuấn Thành','29/09/2026','28/09/2026','Done','feature/14-technician-persistence',14,'0c0d2ef83feb1ff7479197b775a0c62d811df124','backend/src/main/java/com/nexora/user/entity/TechnicianProfile.java','Profile/skill/service area persistence'],
  ['CP2',2,19,'#33 / NEX-019','UC18; UC20','Ticket core persistence','Phan Tuấn Thành','05/10/2026','03/10/2026','Done','feature/25-ticket-core-persistence',33,'45aee8d9e386dcfa490b3fc6c726e5768a4faa29','backend/src/main/java/com/nexora/ticket/entity/Ticket.java','Ticket entity/repository; không phải create API'],
  ['CP2',2,20,'#34 / NEX-020','UC21; UC39','Dynamic values, history, attachment persistence','Phan Tuấn Thành','07/10/2026','05/10/2026','Done','feature/26-ticket-supporting-persistence',34,'ee11d141fad2bf2c52a5b6340039550f1ffce15f','backend/src/main/java/com/nexora/ticket/entity/TicketFieldValue.java','Metadata attachment; không phải bytes API'],
  ['CP2',2,21,'#35 / NEX-021','UC19; UC20; UC21','API đọc Ticket list/detail và hai màn hình','Phan Tuấn Thành','09/10/2026','07/10/2026','Done','feature/27-ticket-read-api',35,'1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f','backend/src/main/java/com/nexora/ticket/service/TicketReadService.java','Ticket List và Ticket Detail thuộc Sprint 2'],
];
const ucRows = [
  ['UC03','Manage Users',[9],'Persistence User/Role; không nhận API quản trị'],
  ['UC04','Manage User Roles',[9],'Role/UserRole entity/repository'],
  ['UC05','View Technician Profiles',[14],'Technician persistence; không nhận view API'],
  ['UC08','Configure Technician Skills',[14],'Skill/TechnicianSkill persistence'],
  ['UC18','Submit Ticket',[11,33],'Vocabulary và Ticket core; không nhận create API'],
  ['UC19','Filter Tickets',[35],'Query/filter và UI đọc'],
  ['UC20','View Tickets',[33,35],'Ticket core và list API/UI'],
  ['UC21','View Ticket Details',[34,35],'Supporting persistence và detail API/UI'],
  ['UC22','Review Ticket',[13],'Workflow contract, không phải endpoint'],
  ['UC23','Assign Technician',[11,13],'Vocabulary/contract, không phải endpoint'],
  ['UC36','Resolve Ticket',[13],'Workflow contract, không phải service'],
  ['UC39','View Ticket Attachments',[34],'Attachment metadata, không phải API bytes'],
];
const commitByIssue = Object.fromEntries(rows.map(r => [r[11],r[12]]));
const sprintForUc = (id) => [...new Set(rows.filter(r => r[4].split(';').map(v => v.trim()).includes(id)).map(r => r[1]))].join(', ');

const wb = Workbook.create();
const main = wb.worksheets.add('Backlog');
main.showGridLines = false;
main.getRange('A1').values = [['NEXORA  |  BACKLOG CHECKPOINT 1 VÀ 2 - PHAN TUẤN THÀNH']];
main.getRange('A2').values = [[`Nguồn Product Backlog: ${source}`]];
main.getRange('A3').values = [['Sprint 1: 4 task / 8 UC liên quan / 3 commit chính. Sprint 2: 3 task / 5 UC liên quan / 3 commit chính. Tổng cộng: 12 UC khác nhau.']];
main.getRange('A4').values = [['Số UC liên quan không phải số UC hoàn thành trọn vẹn; ngày commit là mốc có source, không thay cho ngày nghiệm thu issue.']];
const headers = ['Checkpoint','Sprint','STT','Task / ID','UC liên quan','Việc cần làm','Chủ sở hữu','Hạn kế hoạch','Commit code đầu','Trạng thái','Branch','Git issue','Git commit','File tại commit','Ranh giới đóng góp'];
main.getRange('A5:O5').values = [headers];
const matrix = rows.map(r => [r[0],r[1],r[2],r[3],r[4],r[5],r[6],r[7],r[8],r[9],r[10],`${base}/issues/${r[11]}`,`${base}/commit/${r[12]}`,`${base}/blob/${r[12]}/${r[13]}`,r[14]]);
main.getRange('A6:O12').values = matrix;
main.getRange('L6:N12').formulas = rows.map(r => [
  `=HYPERLINK("${base}/issues/${r[11]}","Issue #${r[11]}")`,
  `=HYPERLINK("${base}/commit/${r[12]}","Commit ${r[12].slice(0,7)}")`,
  `=HYPERLINK("${base}/blob/${r[12]}/${r[13]}","Mở ${r[13].split('/').at(-1)}")`,
]);
main.getRange('A1:O12').format.font = {name:'Arial',size:10,color:'#172B4D'};
main.getRange('A1:O1').format = {fill:'#15375D',font:{name:'Arial',size:16,bold:true,color:'#FFFFFF'}};
main.getRange('A5:O5').format = {fill:'#1E5A86',font:{name:'Arial',size:10,bold:true,color:'#FFFFFF'},wrapText:true};
main.getRange('A2:O4').format.font = {name:'Arial',size:9,color:'#526579'};
main.getRange('A5:O12').format.wrapText = true;
main.getRange('A6:O12').format.rowHeight = 52;
main.getRange('A5:O5').format.rowHeight = 34;
for (const [col,width] of Object.entries({A:14,B:9,C:7,D:18,E:20,F:47,G:23,H:18,I:18,J:13,K:43,L:66,M:76,N:110,O:45})) main.getRange(`${col}:${col}`).format.columnWidth = width;
main.getRange('A6:O9').format.fill = '#EDF5FB';
main.getRange('A10:O12').format.fill = '#F7FAFD';
main.getRange('A5:O12').format.borders = {preset:'all',style:'thin',color:'#D4DFE8'};

const uc = wb.worksheets.add('UC Git links');
uc.showGridLines = false;
uc.getRange('A1').values = [['LIÊN KẾT GIT THEO TỪNG USE CASE']];
uc.getRange('A2').values = [['Sprint 1: 8 UC liên quan. Sprint 2: 5 UC liên quan. UC18 thuộc cả hai; tổng 12 UC khác nhau.']];
uc.getRange('A3').values = [['Cột Issue và Commit mở trực tiếp GitHub; cột phạm vi phân biệt code nền tảng với luồng UC đã thực hiện.']];
uc.getRange('A4:H4').values = [['UC ID','Tên Use Case','Sprint','Issue chính','Issue thêm','Commit chính','Commit thêm','Phạm vi cá nhân']];
uc.getRange('A5:H16').values = ucRows.map(r => [r[0],r[1],sprintForUc(r[0]),`${base}/issues/${r[2][0]}`,r[2][1] ? `${base}/issues/${r[2][1]}` : '',`${base}/commit/${commitByIssue[r[2][0]]}`,r[2][1] ? `${base}/commit/${commitByIssue[r[2][1]]}` : '',r[3]]);
uc.getRange('D5:D16').formulas = ucRows.map(r => [`=HYPERLINK("${base}/issues/${r[2][0]}","Issue #${r[2][0]}")`]);
uc.getRange('F5:F16').formulas = ucRows.map(r => [`=HYPERLINK("${base}/commit/${commitByIssue[r[2][0]]}","${commitByIssue[r[2][0]].slice(0,7)}")`]);
ucRows.forEach((r,i) => {
  if (r[2][1]) {
    uc.getRange(`E${i+5}`).formulas = [[`=HYPERLINK("${base}/issues/${r[2][1]}","Issue #${r[2][1]}")`]];
    uc.getRange(`G${i+5}`).formulas = [[`=HYPERLINK("${base}/commit/${commitByIssue[r[2][1]]}","${commitByIssue[r[2][1]].slice(0,7)}")`]];
  }
});
uc.getRange('A1:H16').format.font = {name:'Arial',size:10,color:'#172B4D'};
uc.getRange('A1:H1').format = {fill:'#15375D',font:{name:'Arial',size:16,bold:true,color:'#FFFFFF'}};
uc.getRange('A4:H4').format = {fill:'#1E5A86',font:{name:'Arial',size:10,bold:true,color:'#FFFFFF'}};
uc.getRange('A5:H16').format.wrapText = true;
uc.getRange('A5:H16').format.rowHeight = 38;
uc.getRange('A4:H16').format.borders = {preset:'all',style:'thin',color:'#D4DFE8'};
for (const [col,width] of Object.entries({A:12,B:34,C:12,D:18,E:18,F:20,G:20,H:58})) uc.getRange(`${col}:${col}`).format.columnWidth = width;

wb.recalculate();
await fs.mkdir(outDir,{recursive:true});
await fs.mkdir(previewDir,{recursive:true});
for (const [name,range] of [['Backlog','A1:J12'],['UC Git links','A1:H16']]) {
  const png = await wb.render({sheetName:name,range,scale:1,format:'png'});
  await fs.writeFile(path.join(previewDir,`${name.replaceAll(' ','_')}.png`),new Uint8Array(await png.arrayBuffer()));
}
const xlsx = await SpreadsheetFile.exportXlsx(wb);
await xlsx.save(path.join(outDir,'Backlog_CP1_CP2.xlsx'));
console.log('Created',path.join(outDir,'Backlog_CP1_CP2.xlsx'));
