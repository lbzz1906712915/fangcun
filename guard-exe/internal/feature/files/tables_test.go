package files

import (
	"archive/zip"
	"bytes"
	"encoding/binary"
	"encoding/csv"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/extrame/xls"
	"github.com/xuri/excelize/v2"
	"golang.org/x/text/encoding/simplifiedchinese"
)

func tableTestFile(t *testing.T, name string) string {
	t.Helper()
	return filepath.Join(t.TempDir(), name)
}

func TestReadCSVCapsAndDelimiter(t *testing.T) {
	path := tableTestFile(t, "big.csv")
	var sb strings.Builder
	sb.WriteString("h")
	for c := 1; c < 45; c++ {
		sb.WriteString(",c")
	}
	sb.WriteString("\n")
	for r := 0; r < 305; r++ {
		sb.WriteString("v")
		for c := 1; c < 45; c++ {
			sb.WriteString(",x")
		}
		sb.WriteString("\n")
	}
	if err := os.WriteFile(path, []byte(sb.String()), 0o644); err != nil {
		t.Fatal(err)
	}
	res, terr := readSpreadsheet(path, "big.csv", ".csv", int64(sb.Len()), "")
	if terr != nil {
		t.Fatalf("read failed: %v", terr)
	}
	if len(res.Header) != 40 || res.TotalCols != 45 || res.DroppedCols != 5 {
		t.Fatalf("bad cols: header=%d totalCols=%d droppedCols=%d", len(res.Header), res.TotalCols, res.DroppedCols)
	}
	if len(res.Rows) != 300 || res.TotalRows == nil || *res.TotalRows != 306 || res.DroppedRows != 5 || !res.Truncated {
		t.Fatalf("bad rows: rows=%d total=%v dropped=%d truncated=%v", len(res.Rows), res.TotalRows, res.DroppedRows, res.Truncated)
	}

	tsv := tableTestFile(t, "tab.csv")
	if err := os.WriteFile(tsv, []byte("a\tb\tc\n1\t2\t3\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	res, terr = readSpreadsheet(tsv, "tab.csv", ".csv", 12, "")
	if terr != nil {
		t.Fatal(terr)
	}
	if len(res.Header) != 3 || res.Header[1] != "b" || len(res.Rows) != 1 || res.Rows[0][2] != "3" {
		t.Fatalf("delimiter sniff failed: %+v", res)
	}
}

func TestReadCSVEncodingAndEmpty(t *testing.T) {
	gbk, err := simplifiedchinese.GB18030.NewEncoder().Bytes([]byte("名称,数量\n苹果,3\n"))
	if err != nil {
		t.Fatal(err)
	}
	path := tableTestFile(t, "gbk.csv")
	if err := os.WriteFile(path, gbk, 0o644); err != nil {
		t.Fatal(err)
	}
	res, terr := readSpreadsheet(path, "gbk.csv", ".csv", int64(len(gbk)), "")
	if terr != nil {
		t.Fatal(terr)
	}
	if len(res.Header) != 2 || res.Header[0] != "名称" || res.Rows[0][1] != "3" {
		t.Fatalf("gb18030 decode failed: %+v", res)
	}
	empty := tableTestFile(t, "empty.csv")
	if err := os.WriteFile(empty, nil, 0o644); err != nil {
		t.Fatal(err)
	}
	res, terr = readSpreadsheet(empty, "empty.csv", ".csv", 0, "")
	if terr != nil {
		t.Fatal(terr)
	}
	if len(res.Header) != 0 || len(res.Rows) != 0 || res.TotalCols != 0 || res.TotalRows == nil || *res.TotalRows != 0 {
		t.Fatalf("empty csv: %+v", res)
	}
}

func TestReadXLSXSheets(t *testing.T) {
	path := tableTestFile(t, "book.xlsx")
	f := excelize.NewFile()
	defer f.Close()
	sh := f.GetSheetName(0)
	if err := f.SetSheetName(sh, "汇总"); err != nil {
		t.Fatal(err)
	}
	if _, err := f.NewSheet("数据"); err != nil {
		t.Fatal(err)
	}
	_ = f.SetCellValue("汇总", "A1", "名称")
	_ = f.SetCellValue("汇总", "B1", "数量")
	_ = f.SetCellValue("汇总", "A2", "苹果")
	_ = f.SetCellValue("汇总", "B2", 3)
	_ = f.SetCellValue("数据", "A1", "Name")
	_ = f.SetCellValue("数据", "B1", "Flag")
	_ = f.SetCellValue("数据", "A2", "x")
	_ = f.SetCellValue("数据", "B2", true)
	if err := f.SaveAs(path); err != nil {
		t.Fatal(err)
	}
	info, _ := os.Stat(path)
	res, terr := readSpreadsheet(path, "book.xlsx", ".xlsx", info.Size(), "")
	if terr != nil {
		t.Fatal(terr)
	}
	if res.Sheet != "汇总" || len(res.Sheets) != 2 || len(res.Header) != 2 || res.Rows[0][0] != "苹果" || res.Rows[0][1] != "3" {
		t.Fatalf("xlsx default sheet: %+v", res)
	}
	res2, terr := readSpreadsheet(path, "book.xlsx", ".xlsx", info.Size(), "数据")
	if terr != nil {
		t.Fatal(terr)
	}
	if res2.Sheet != "数据" || res2.Rows[0][1] != "1" || *res2.TotalRows != 2 {
		t.Fatalf("xlsx picked sheet: %+v", res2)
	}
	if _, terr := readSpreadsheet(path, "book.xlsx", ".xlsx", info.Size(), "没有"); terr == nil || terr.code != "no-such-sheet" {
		t.Fatalf("want no-such-sheet, got %v", terr)
	}
}

func writeODSFixture(t *testing.T, path string) {
	t.Helper()
	content := `<?xml version="1.0" encoding="UTF-8"?>
<office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0" office:version="1.3">
<office:body><office:spreadsheet>
<table:table table:name="第一张">
<table:table-column table:number-columns-repeated="4"/>
<table:table-row><table:table-cell office:value-type="string"><text:p>姓名</text:p></table:table-cell><table:table-cell office:value-type="string"><text:p>数量</text:p></table:table-cell></table:table-row>
<table:table-row><table:table-cell office:value-type="string"><text:p>苹果</text:p></table:table-cell><table:table-cell office:value-type="float" office:value="3"><text:p>3</text:p></table:table-cell><table:table-cell table:number-columns-repeated="2"/></table:table-row>
<table:table-row table:number-rows-repeated="1000"><table:table-cell table:number-columns-repeated="4"/></table:table-row>
</table:table>
<table:table table:name="第二张">
<table:table-row><table:table-cell office:value-type="string"><text:p>A</text:p></table:table-cell><table:table-cell office:value-type="string"><text:p>B</text:p></table:table-cell><table:table-cell office:value-type="string"><text:p>C</text:p></table:table-cell></table:table-row>
<table:table-row><table:table-cell office:value-type="string"><text:p>合并</text:p></table:table-cell><table:covered-table-cell/><table:table-cell office:value-type="boolean" office:boolean-value="true"><text:p>TRUE</text:p></table:table-cell></table:table-row>
</table:table>
</office:spreadsheet></office:body></office:document-content>`
	zf, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	zw := zip.NewWriter(zf)
	w, err := zw.Create("content.xml")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := w.Write([]byte(content)); err != nil {
		t.Fatal(err)
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := zf.Close(); err != nil {
		t.Fatal(err)
	}
}

func TestReadODSRepeatsAndCovered(t *testing.T) {
	path := tableTestFile(t, "book.ods")
	writeODSFixture(t, path)
	info, _ := os.Stat(path)
	res, terr := readSpreadsheet(path, "book.ods", ".ods", info.Size(), "")
	if terr != nil {
		t.Fatal(terr)
	}
	if res.Sheet != "第一张" || len(res.Sheets) != 2 || len(res.Header) != 2 || res.Rows[0][1] != "3" || *res.TotalRows != 2 {
		t.Fatalf("ods default: %+v", res)
	}
	res2, terr := readSpreadsheet(path, "book.ods", ".ods", info.Size(), "第二张")
	if terr != nil {
		t.Fatal(terr)
	}
	if res2.Sheet != "第二张" || len(res2.Header) != 3 || res2.Rows[0][0] != "合并" || res2.Rows[0][1] != "" || res2.Rows[0][2] != "TRUE" {
		t.Fatalf("ods covered cell: %+v", res2)
	}
}

func TestReadXLS(t *testing.T) {
	path := tableTestFile(t, "old.xls")
	wb := xls.NewWorkBook()
	sh, err := wb.AddSheet("表格")
	if err != nil {
		t.Fatal(err)
	}
	_ = sh.SetString(0, 0, "名称")
	_ = sh.SetString(0, 1, "数量")
	_ = sh.SetString(1, 0, "苹果")
	_ = sh.SetNumber(1, 1, 3)
	f, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := wb.WriteTo(f); err != nil {
		t.Fatal(err)
	}
	f.Close()
	info, _ := os.Stat(path)
	res, terr := readSpreadsheet(path, "old.xls", ".xls", info.Size(), "")
	if terr != nil {
		t.Fatal(terr)
	}
	if res.Sheet != "表格" || len(res.Header) != 2 || res.Rows[0][1] != "3" || *res.TotalRows != 2 {
		t.Fatalf("xls: %+v", res)
	}
}

func writeMinimalXLSB(t *testing.T, path string) {
	t.Helper()
	writeID := func(buf *bytes.Buffer, id int) {
		for {
			b := id & 0xFF
			id >>= 8
			if id > 0 {
				buf.WriteByte(byte(b) | 0x80)
			} else {
				buf.WriteByte(byte(b) &^ 0x80)
				break
			}
		}
	}
	writeLen := func(buf *bytes.Buffer, n int) {
		for {
			b := n & 0x7F
			n >>= 7
			if n > 0 {
				buf.WriteByte(byte(b) | 0x80)
			} else {
				buf.WriteByte(byte(b))
				break
			}
		}
	}
	writeRec := func(buf *bytes.Buffer, id int, payload []byte) {
		writeID(buf, id)
		writeLen(buf, len(payload))
		buf.Write(payload)
	}
	le32 := func(v uint32) []byte {
		b := make([]byte, 4)
		binary.LittleEndian.PutUint32(b, v)
		return b
	}
	encStr := func(s string) []byte {
		runes := []rune(s)
		var sb bytes.Buffer
		_ = binary.Write(&sb, binary.LittleEndian, uint32(len(runes)))
		for _, r := range runes {
			_ = binary.Write(&sb, binary.LittleEndian, uint16(r))
		}
		return sb.Bytes()
	}
	var wb bytes.Buffer
	writeRec(&wb, 0x0183, nil)
	writeRec(&wb, 0x018F, nil)
	var sheetRec bytes.Buffer
	sheetRec.Write(le32(0))
	sheetRec.Write(le32(1))
	sheetRec.Write(encStr("rId1"))
	sheetRec.Write(encStr("TestSheet"))
	writeRec(&wb, 0x019C, sheetRec.Bytes())
	writeRec(&wb, 0x0190, nil)
	writeRec(&wb, 0x0184, nil)

	var sst bytes.Buffer
	sstPayload := append(le32(1), le32(1)...)
	writeRec(&sst, 0x019F, sstPayload)
	writeRec(&sst, 0x0013, append([]byte{0}, encStr("hello")...))
	writeRec(&sst, 0x01A0, nil)

	var ws bytes.Buffer
	writeRec(&ws, 0x0181, nil)
	writeRec(&ws, 0x0194, append(append(le32(0), le32(0)...), append(le32(0), le32(1)...)...))
	writeRec(&ws, 0x0191, nil)
	writeRec(&ws, 0x0000, le32(0))
	var floatCell bytes.Buffer
	floatCell.Write(le32(0))
	floatCell.Write(le32(0))
	var f64 [8]byte
	binary.LittleEndian.PutUint64(f64[:], 0x4045000000000000)
	floatCell.Write(f64[:])
	writeRec(&ws, 0x0005, floatCell.Bytes())
	var strCell bytes.Buffer
	strCell.Write(le32(1))
	strCell.Write(le32(0))
	strCell.Write(le32(0))
	writeRec(&ws, 0x0007, strCell.Bytes())
	writeRec(&ws, 0x0192, nil)
	writeRec(&ws, 0x0182, nil)

	f, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	zw := zip.NewWriter(f)
	add := func(name string, data []byte) {
		w, err := zw.Create(name)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := w.Write(data); err != nil {
			t.Fatal(err)
		}
	}
	add("xl/_rels/workbook.bin.rels", []byte(`<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.bin"/></Relationships>`))
	add("xl/workbook.bin", wb.Bytes())
	add("xl/sharedStrings.bin", sst.Bytes())
	add("xl/worksheets/sheet1.bin", ws.Bytes())
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}
}

func TestReadXLSB(t *testing.T) {
	path := tableTestFile(t, "book.xlsb")
	writeMinimalXLSB(t, path)
	info, _ := os.Stat(path)
	res, terr := readSpreadsheet(path, "book.xlsb", ".xlsb", info.Size(), "")
	if terr != nil {
		t.Fatal(terr)
	}
	if res.Sheet != "TestSheet" || len(res.Header) != 2 || res.Header[0] != "42" || res.Header[1] != "hello" || *res.TotalRows != 1 {
		t.Fatalf("xlsb: %+v", res)
	}
}

func TestCSVTruncatedUnknownTotal(t *testing.T) {
	path := tableTestFile(t, "huge.csv")
	f, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	w := csv.NewWriter(f)
	_ = w.Write([]string{"a", "b"})
	line := strings.Repeat("x", 1000)
	for i := 0; i < 2000; i++ {
		_ = w.Write([]string{line, "1"})
	}
	w.Flush()
	f.Close()
	info, _ := os.Stat(path)
	res, terr := readSpreadsheet(path, "huge.csv", ".csv", info.Size(), "")
	if terr != nil {
		t.Fatal(terr)
	}
	if res.TotalRows != nil || !res.Truncated || len(res.Rows) != 300 {
		t.Fatalf("truncated csv: total=%v truncated=%v rows=%d", res.TotalRows, res.Truncated, len(res.Rows))
	}
}
