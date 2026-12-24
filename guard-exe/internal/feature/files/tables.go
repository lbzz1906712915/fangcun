package files

import (
	"archive/zip"
	"bytes"
	"encoding/csv"
	"encoding/xml"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path"
	"strconv"
	"strings"
	"unicode/utf8"

	"github.com/TsubasaBE/go-xlsb"
	"github.com/extrame/xls"
	"github.com/xuri/excelize/v2"
	"golang.org/x/text/encoding/simplifiedchinese"
	"golang.org/x/text/encoding/unicode"
	"golang.org/x/text/transform"
)

const (
	tableMaxDataRows   = 300
	tableMaxCols       = 40
	tableMaxSheetXML   = 12 << 20
	tableMaxZipXML     = 128 << 20
	tableMaxBinaryFile = 64 << 20
	csvTableMaxBytes   = 1500 * 1024
	tableMaxCount      = 1 << 30
)

var spreadsheetSuffixes = map[string]bool{
	".csv": true, ".tsv": true, ".tab": true,
	".xlsx": true, ".xlsm": true, ".xltx": true, ".xltm": true, ".xlam": true,
	".xls": true, ".xlsb": true,
	".ods": true, ".fods": true,
}

func isSpreadsheetSuffix(suffix string) bool { return spreadsheetSuffixes[suffix] }

type tableError struct {
	status  int
	code    string
	message string
	extra   map[string]any
}

func (e *tableError) Error() string { return e.message }

func tableErr(code, message string, extra map[string]any) *tableError {
	return &tableError{status: http.StatusBadRequest, code: code, message: message, extra: extra}
}

type tableResult struct {
	Sheet       string
	Sheets      []string
	Header      []string
	Rows        [][]string
	TotalRows   *int
	TotalCols   int
	DroppedRows int
	DroppedCols int
	Truncated   bool
}

type tableBuilder struct {
	maxDataRows   int
	maxCols       int
	rows          [][]string
	committed     int
	pendingBlank  int
	started       bool
	totalCols     int
	unknownTotal  bool
	truncatedBits bool
}

func newTableBuilder() *tableBuilder {
	return &tableBuilder{maxDataRows: tableMaxDataRows, maxCols: tableMaxCols}
}

func clampCount(n int64) int {
	if n <= 0 {
		return 0
	}
	if n > tableMaxCount {
		return tableMaxCount
	}
	return int(n)
}

func addCount(a, b int) int {
	if b <= 0 {
		return a
	}
	if a >= tableMaxCount-b {
		return tableMaxCount
	}
	return a + b
}

func (b *tableBuilder) flushPending() {
	if b.pendingBlank <= 0 || !b.started {
		b.pendingBlank = 0
		return
	}
	b.committed = addCount(b.committed, b.pendingBlank)
	limit := b.maxDataRows + 1
	for i := 0; i < b.pendingBlank && len(b.rows) < limit; i++ {
		b.rows = append(b.rows, nil)
	}
	b.pendingBlank = 0
}

func (b *tableBuilder) AddBlankRows(n int) {
	if !b.started || n <= 0 {
		return
	}
	b.pendingBlank = addCount(b.pendingBlank, clampCount(int64(n)))
}

func (b *tableBuilder) AddRow(cells []string, width int) {
	b.AddRepeatedRow(cells, width, 1)
}

func (b *tableBuilder) AddRepeatedRow(cells []string, width, repeat int) {
	if repeat <= 0 || width <= 0 {
		if width <= 0 {
			b.AddBlankRows(repeat)
		}
		return
	}
	if !b.started {
		b.started = true
	}
	b.flushPending()
	if width > b.totalCols {
		b.totalCols = width
	}
	limit := b.maxDataRows + 1
	if len(b.rows) < limit {
		w := width
		if w > b.maxCols {
			w = b.maxCols
		}
		base := make([]string, w)
		copy(base, cells)
		space := limit - len(b.rows)
		n := repeat
		if n > space {
			n = space
		}
		for i := 0; i < n; i++ {
			b.rows = append(b.rows, base)
		}
	}
	b.committed = addCount(b.committed, repeat)
}

func (b *tableBuilder) Result(sheet string, sheets []string) tableResult {
	shownCols := b.totalCols
	if shownCols > b.maxCols {
		shownCols = b.maxCols
	}
	if shownCols < 0 {
		shownCols = 0
	}
	header := make([]string, shownCols)
	rows := make([][]string, 0)
	if len(b.rows) > 0 {
		copy(header, b.rows[0])
		for _, row := range b.rows[1:] {
			out := make([]string, shownCols)
			copy(out, row)
			rows = append(rows, out)
		}
	}
	var totalRows *int
	droppedRows := 0
	if !b.unknownTotal {
		tr := b.committed
		totalRows = &tr
		dataTotal := tr - 1
		if dataTotal < 0 {
			dataTotal = 0
		}
		if dataTotal > len(rows) {
			droppedRows = dataTotal - len(rows)
		}
	}
	droppedCols := b.totalCols - shownCols
	if droppedCols < 0 {
		droppedCols = 0
	}
	if sheets == nil {
		sheets = []string{}
	}
	return tableResult{
		Sheet: sheet, Sheets: sheets, Header: header, Rows: rows,
		TotalRows: totalRows, TotalCols: b.totalCols,
		DroppedRows: droppedRows, DroppedCols: droppedCols,
		Truncated: b.truncatedBits || droppedRows > 0 || droppedCols > 0,
	}
}

func readSpreadsheet(target, name, suffix string, size int64, wantedSheet string) (tableResult, *tableError) {
	switch suffix {
	case ".csv", ".tsv", ".tab":
		return readCSVTable(target, suffix, size)
	case ".xlsx", ".xlsm", ".xltx", ".xltm", ".xlam":
		return readXLSXTable(target, wantedSheet, size)
	case ".xls":
		return readXLSTable(target, wantedSheet, size)
	case ".xlsb":
		return readXLSBTable(target, wantedSheet, size)
	case ".ods", ".fods":
		return readODSTable(target, suffix, wantedSheet)
	}
	return tableResult{}, tableErr("table-read-failed", "这个表格格式暂不支持预览", nil)
}

func decodeTableBytes(raw []byte) string {
	if len(raw) >= 3 && raw[0] == 0xEF && raw[1] == 0xBB && raw[2] == 0xBF {
		return string(raw[3:])
	}
	if len(raw) >= 2 && ((raw[0] == 0xFF && raw[1] == 0xFE) || (raw[0] == 0xFE && raw[1] == 0xFF)) {
		var dec transform.Transformer
		if raw[0] == 0xFF {
			dec = unicode.UTF16(unicode.LittleEndian, unicode.ExpectBOM).NewDecoder()
		} else {
			dec = unicode.UTF16(unicode.BigEndian, unicode.ExpectBOM).NewDecoder()
		}
		if out, _, err := transform.Bytes(dec, raw); err == nil {
			return string(out)
		}
	}
	if utf8.Valid(raw) {
		return string(raw)
	}
	if out, _, err := transform.Bytes(simplifiedchinese.GB18030.NewDecoder(), raw); err == nil {
		return string(out)
	}
	return string(raw)
}

func sniffCSVDelimiter(text, suffix string) rune {
	if suffix == ".tsv" || suffix == ".tab" {
		return '\t'
	}
	line := text
	if i := strings.IndexAny(line, "\r\n"); i >= 0 {
		line = line[:i]
	}
	counts := map[rune]int{',': 0, '\t': 0, ';': 0}
	quoted := false
	for _, r := range line {
		if r == '"' {
			quoted = !quoted
			continue
		}
		if quoted {
			continue
		}
		if r == ',' || r == '\t' || r == ';' {
			counts[r]++
		}
	}
	best := ','
	for _, r := range []rune{',', '\t', ';'} {
		if counts[r] > counts[best] {
			best = r
		}
	}
	return best
}

func readCSVTable(target, suffix string, size int64) (tableResult, *tableError) {
	f, err := os.Open(target)
	if err != nil {
		return tableResult{}, tableErr("read-failed", "读取失败："+err.Error(), nil)
	}
	defer f.Close()
	truncated := size > csvTableMaxBytes
	raw := make([]byte, csvTableMaxBytes)
	n, err := io.ReadFull(f, raw)
	if err != nil && !errors.Is(err, io.EOF) && !errors.Is(err, io.ErrUnexpectedEOF) {
		return tableResult{}, tableErr("read-failed", "读取失败："+err.Error(), nil)
	}
	raw = raw[:n]
	if truncated {
		if idx := bytes.LastIndexByte(raw, '\n'); idx >= 0 {
			raw = raw[:idx+1]
		} else {
			raw = nil
		}
	}
	text := decodeTableBytes(raw)
	delim := sniffCSVDelimiter(text, suffix)
	rdr := csv.NewReader(strings.NewReader(text))
	rdr.Comma = delim
	rdr.FieldsPerRecord = -1
	rdr.LazyQuotes = true
	rdr.ReuseRecord = false
	b := newTableBuilder()
	for {
		rec, err := rdr.Read()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return tableResult{}, tableErr("table-read-failed", "表格解析失败："+err.Error(), nil)
		}
		width := len(rec)
		for width > 0 && rec[width-1] == "" {
			width--
		}
		b.AddRow(rec, width)
	}
	if truncated {
		b.unknownTotal = true
		b.truncatedBits = true
	}
	return b.Result("", []string{}), nil
}

type xlsxSheetInfo struct {
	name string
	rel  string
	path string
}

func attrValue(se xml.StartElement, local string) string {
	for _, a := range se.Attr {
		if a.Name.Local == local {
			return a.Value
		}
	}
	return ""
}

func readZipEntry(zr *zip.Reader, name string) ([]byte, error) {
	for _, f := range zr.File {
		if strings.TrimPrefix(strings.ReplaceAll(f.Name, "\\", "/"), "/") == name {
			rc, err := f.Open()
			if err != nil {
				return nil, err
			}
			defer rc.Close()
			if f.UncompressedSize64 > tableMaxZipXML {
				return nil, errors.New("entry too large")
			}
			return io.ReadAll(rc)
		}
	}
	return nil, os.ErrNotExist
}

func resolveZipTarget(baseDir, target string) string {
	t := strings.ReplaceAll(target, "\\", "/")
	if strings.HasPrefix(t, "/") {
		return strings.TrimPrefix(path.Clean(t), "/")
	}
	return path.Clean(path.Join(baseDir, t))
}

func parseXlsxWorkbookSheets(zr *zip.Reader) ([]xlsxSheetInfo, error) {
	entries := make(map[string]*zip.File, len(zr.File))
	for _, f := range zr.File {
		entries[strings.TrimPrefix(strings.ReplaceAll(f.Name, "\\", "/"), "/")] = f
	}
	wbPath := "xl/workbook.xml"
	if _, ok := entries[wbPath]; !ok {
		if raw, err := readZipEntry(zr, "_rels/.rels"); err == nil {
			dec := xml.NewDecoder(bytes.NewReader(raw))
			for {
				tok, err := dec.Token()
				if err != nil {
					break
				}
				if se, ok := tok.(xml.StartElement); ok && se.Name.Local == "Relationship" {
					typ := attrValue(se, "Type")
					if strings.HasSuffix(typ, "/officeDocument") {
						if target := attrValue(se, "Target"); target != "" {
							wbPath = resolveZipTarget("", target)
							break
						}
					}
				}
			}
		}
	}
	if _, ok := entries[wbPath]; !ok {
		return nil, errors.New("workbook.xml missing")
	}
	relMap := map[string]struct{ target, typ string }{}
	relPath := path.Join(path.Dir(wbPath), "_rels", path.Base(wbPath)+".rels")
	if raw, err := readZipEntry(zr, relPath); err == nil {
		dec := xml.NewDecoder(bytes.NewReader(raw))
		for {
			tok, err := dec.Token()
			if err != nil {
				break
			}
			if se, ok := tok.(xml.StartElement); ok && se.Name.Local == "Relationship" {
				id := attrValue(se, "Id")
				if id != "" {
					relMap[id] = struct{ target, typ string }{attrValue(se, "Target"), attrValue(se, "Type")}
				}
			}
		}
	}
	raw, err := readZipEntry(zr, wbPath)
	if err != nil {
		return nil, err
	}
	dec := xml.NewDecoder(bytes.NewReader(raw))
	var out []xlsxSheetInfo
	baseDir := path.Dir(wbPath)
	for {
		tok, err := dec.Token()
		if err != nil {
			break
		}
		se, ok := tok.(xml.StartElement)
		if !ok || se.Name.Local != "sheet" {
			continue
		}
		name := attrValue(se, "name")
		if name == "" {
			continue
		}
		rid := attrValue(se, "id")
		rel, ok := relMap[rid]
		if !ok || rel.target == "" {
			continue
		}
		if rel.typ != "" && !strings.HasSuffix(rel.typ, "/worksheet") {
			continue
		}
		sheetPath := resolveZipTarget(baseDir, rel.target)
		if _, ok := entries[sheetPath]; !ok {
			continue
		}
		out = append(out, xlsxSheetInfo{name: name, rel: rid, path: sheetPath})
	}
	return out, nil
}

func selectSheet(names []string, wanted string) (int, *tableError) {
	if len(names) == 0 {
		return -1, tableErr("table-read-failed", "这个表格里没有工作表", nil)
	}
	if wanted == "" {
		return 0, nil
	}
	for i, n := range names {
		if n == wanted {
			return i, nil
		}
	}
	return -1, tableErr("no-such-sheet", fmt.Sprintf("表格里没有名为「%s」的工作表", wanted), map[string]any{"sheets": names})
}

func readXLSXTable(target, wantedSheet string, size int64) (tableResult, *tableError) {
	zr, err := zip.OpenReader(target)
	if err != nil {
		return tableResult{}, tableErr("table-read-failed", "表格读取失败："+err.Error(), nil)
	}
	var xmlTotal int64
	for _, f := range zr.File {
		lower := strings.ToLower(f.Name)
		if strings.HasSuffix(lower, ".xml") || strings.HasSuffix(lower, ".rels") {
			xmlTotal += int64(f.UncompressedSize64)
			if xmlTotal > tableMaxZipXML {
				zr.Close()
				return tableResult{}, tableErr("table-too-large", "表格文件太大，暂不支持预览", nil)
			}
		}
	}
	infos, err := parseXlsxWorkbookSheets(&zr.Reader)
	if err != nil {
		zr.Close()
		return tableResult{}, tableErr("table-read-failed", "表格读取失败："+err.Error(), nil)
	}
	names := make([]string, len(infos))
	for i, info := range infos {
		names[i] = info.name
	}
	idx, terr := selectSheet(names, wantedSheet)
	if terr != nil {
		zr.Close()
		return tableResult{}, terr
	}
	sheetPath := infos[idx].path
	for _, f := range zr.File {
		if strings.TrimPrefix(strings.ReplaceAll(f.Name, "\\", "/"), "/") == sheetPath && f.UncompressedSize64 > tableMaxSheetXML {
			zr.Close()
			return tableResult{}, tableErr("table-too-large", "工作表太大（解压后超过 12 MB），暂不支持预览", nil)
		}
	}
	zr.Close()

	f, err := os.Open(target)
	if err != nil {
		return tableResult{}, tableErr("read-failed", "读取失败："+err.Error(), nil)
	}
	book, err := excelize.OpenReader(f, excelize.Options{
		RawCellValue:      true,
		UnzipSizeLimit:    tableMaxZipXML,
		UnzipXMLSizeLimit: tableMaxSheetXML,
	})
	f.Close()
	if err != nil {
		return tableResult{}, tableErr("table-read-failed", "表格读取失败："+err.Error(), nil)
	}
	defer book.Close()

	rowsIter, err := book.Rows(infos[idx].name)
	if err != nil {
		return tableResult{}, tableErr("table-read-failed", "工作表读取失败："+err.Error(), nil)
	}
	defer rowsIter.Close()
	b := newTableBuilder()
	for rowsIter.Next() {
		cols, err := rowsIter.Columns(excelize.Options{RawCellValue: true})
		if err != nil {
			return tableResult{}, tableErr("table-read-failed", "工作表读取失败："+err.Error(), nil)
		}
		width := len(cols)
		for width > 0 && cols[width-1] == "" {
			width--
		}
		b.AddRow(cols, width)
	}
	if err := rowsIter.Error(); err != nil {
		return tableResult{}, tableErr("table-read-failed", "工作表读取失败："+err.Error(), nil)
	}
	return b.Result(infos[idx].name, names), nil
}

func readXLSTable(target, wantedSheet string, size int64) (tableResult, *tableError) {
	if size > tableMaxBinaryFile {
		return tableResult{}, tableErr("table-too-large", "表格文件太大，暂不支持预览", nil)
	}
	book, closer, err := xls.OpenWithCloser(target, "utf-8")
	if err != nil {
		return tableResult{}, tableErr("table-read-failed", "表格读取失败："+err.Error(), nil)
	}
	if closer != nil {
		defer closer.Close()
	}
	names := book.SheetNames()
	idx, terr := selectSheet(names, wantedSheet)
	if terr != nil {
		return tableResult{}, terr
	}
	sheet := book.GetSheet(idx)
	if sheet == nil {
		return tableResult{}, tableErr("table-read-failed", "工作表读取失败：找不到这张工作表", nil)
	}
	b := newTableBuilder()
	for i := 0; i <= int(sheet.MaxRow); i++ {
		row := sheet.Row(i)
		if row == nil || row.IsEmpty() {
			b.AddBlankRows(1)
			continue
		}
		last := row.LastCol()
		if last > 0xFFFF {
			last = 0xFFFF
		}
		lastNonEmpty := -1
		for j := last; j >= 0; j-- {
			if row.Col(j) != "" {
				lastNonEmpty = j
				break
			}
		}
		if lastNonEmpty < 0 {
			b.AddBlankRows(1)
			continue
		}
		width := lastNonEmpty + 1
		show := width
		if show > tableMaxCols {
			show = tableMaxCols
		}
		cells := make([]string, show)
		for j := 0; j < show; j++ {
			cells[j] = row.Col(j)
		}
		b.AddRow(cells, width)
	}
	return b.Result(names[idx], names), nil
}

func xlsbRawString(v any) string {
	switch x := v.(type) {
	case nil:
		return ""
	case string:
		return x
	case float64:
		return strconv.FormatFloat(x, 'f', -1, 64)
	case float32:
		return strconv.FormatFloat(float64(x), 'f', -1, 32)
	case bool:
		if x {
			return "TRUE"
		}
		return "FALSE"
	case int:
		return strconv.Itoa(x)
	case int64:
		return strconv.FormatInt(x, 10)
	default:
		return fmt.Sprint(x)
	}
}

func checkXLSBZip(target string) *tableError {
	zr, err := zip.OpenReader(target)
	if err != nil {
		return tableErr("table-read-failed", "表格读取失败："+err.Error(), nil)
	}
	defer zr.Close()
	var total int64
	for _, f := range zr.File {
		if strings.HasPrefix(f.Name, "xl/media/") {
			continue
		}
		total += int64(f.UncompressedSize64)
		if strings.HasPrefix(f.Name, "xl/worksheets/") && f.UncompressedSize64 > tableMaxSheetXML {
			return tableErr("table-too-large", "工作表太大（解压后超过 12 MB），暂不支持预览", nil)
		}
		if total > tableMaxZipXML {
			return tableErr("table-too-large", "表格文件太大，暂不支持预览", nil)
		}
	}
	return nil
}

func readXLSBTable(target, wantedSheet string, size int64) (tableResult, *tableError) {
	if size > tableMaxBinaryFile {
		return tableResult{}, tableErr("table-too-large", "表格文件太大，暂不支持预览", nil)
	}
	if terr := checkXLSBZip(target); terr != nil {
		return tableResult{}, terr
	}
	book, err := xlsb.Open(target)
	if err != nil {
		return tableResult{}, tableErr("table-read-failed", "表格读取失败："+err.Error(), nil)
	}
	defer book.Close()
	names := book.Sheets()
	idx, terr := selectSheet(names, wantedSheet)
	if terr != nil {
		return tableResult{}, terr
	}
	sheet, err := book.Sheet(idx + 1)
	if err != nil {
		return tableResult{}, tableErr("table-read-failed", "工作表读取失败："+err.Error(), nil)
	}
	b := newTableBuilder()
	nextRow := 0
	for row := range sheet.Rows(true) {
		if len(row) == 0 {
			continue
		}
		rowIdx := row[0].R
		if rowIdx < 0 {
			continue
		}
		if rowIdx > nextRow {
			b.AddBlankRows(rowIdx - nextRow)
		}
		nextRow = rowIdx + 1
		width := 0
		for _, c := range row {
			if c.C < 0 {
				continue
			}
			if xlsbRawString(c.V) == "" {
				continue
			}
			if c.C+1 > width {
				width = c.C + 1
			}
		}
		if width <= 0 {
			b.AddBlankRows(1)
			continue
		}
		show := width
		if show > tableMaxCols {
			show = tableMaxCols
		}
		cells := make([]string, show)
		for _, c := range row {
			if c.C < 0 || c.C >= show {
				continue
			}
			cells[c.C] = xlsbRawString(c.V)
		}
		b.AddRow(cells, width)
	}
	if sheet.Err != nil {
		return tableResult{}, tableErr("table-read-failed", "工作表读取失败："+sheet.Err.Error(), nil)
	}
	return b.Result(names[idx], names), nil
}

func parseODSRepeat(raw string) int {
	if raw == "" {
		return 1
	}
	n, err := strconv.ParseInt(strings.TrimSpace(raw), 10, 64)
	if err != nil || n < 1 {
		return 1
	}
	return clampCount(n)
}

type odsCellState struct {
	valueType    string
	value        string
	dateValue    string
	timeValue    string
	booleanValue string
	stringValue  string
	text         strings.Builder
	repeat       int
	covered      bool
}

func (c *odsCellState) reset() {
	c.valueType = ""
	c.value = ""
	c.dateValue = ""
	c.timeValue = ""
	c.booleanValue = ""
	c.stringValue = ""
	c.text.Reset()
	c.repeat = 1
	c.covered = false
}

func (c *odsCellState) displayValue() string {
	if c.covered {
		return ""
	}
	switch c.valueType {
	case "float", "percentage", "currency":
		if c.value != "" {
			return c.value
		}
	case "date":
		if c.dateValue != "" {
			return c.dateValue
		}
		if c.value != "" {
			return c.value
		}
	case "time":
		if c.timeValue != "" {
			return c.timeValue
		}
		if c.value != "" {
			return c.value
		}
	case "boolean":
		if strings.EqualFold(c.booleanValue, "true") {
			return "TRUE"
		}
		if strings.EqualFold(c.booleanValue, "false") {
			return "FALSE"
		}
	case "string":
		if c.stringValue != "" {
			return c.stringValue
		}
	}
	if text := c.text.String(); text != "" {
		return text
	}
	if c.value != "" {
		return c.value
	}
	return c.stringValue
}

func readODSTable(target, suffix, wantedSheet string) (tableResult, *tableError) {
	var raw io.Reader
	var cleanup func()
	head := make([]byte, 4)
	f, err := os.Open(target)
	if err != nil {
		return tableResult{}, tableErr("read-failed", "读取失败："+err.Error(), nil)
	}
	n, _ := io.ReadFull(f, head)
	head = head[:n]
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		f.Close()
		return tableResult{}, tableErr("read-failed", "读取失败："+err.Error(), nil)
	}
	if n >= 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4 {
		f.Close()
		zr, err := zip.OpenReader(target)
		if err != nil {
			return tableResult{}, tableErr("table-read-failed", "表格读取失败："+err.Error(), nil)
		}
		var cf *zip.File
		for _, zf := range zr.File {
			name := strings.TrimPrefix(strings.ReplaceAll(zf.Name, "\\", "/"), "/")
			if name == "content.xml" || (cf == nil && strings.HasSuffix(name, "/content.xml")) {
				cf = zf
				if name == "content.xml" {
					break
				}
			}
		}
		if cf == nil {
			zr.Close()
			return tableResult{}, tableErr("table-read-failed", "表格读取失败：缺少 content.xml", nil)
		}
		if cf.UncompressedSize64 > 64<<20 {
			zr.Close()
			return tableResult{}, tableErr("table-too-large", "表格文件太大，暂不支持预览", nil)
		}
		rc, err := cf.Open()
		if err != nil {
			zr.Close()
			return tableResult{}, tableErr("table-read-failed", "表格读取失败："+err.Error(), nil)
		}
		raw = rc
		cleanup = func() { rc.Close(); zr.Close() }
	} else {
		if suffix == ".ods" {
			f.Close()
			return tableResult{}, tableErr("table-read-failed", "表格读取失败：不是有效的 ODS 文件", nil)
		}
		raw = f
		cleanup = func() { f.Close() }
	}
	defer cleanup()

	b := newTableBuilder()
	dec := xml.NewDecoder(raw)
	inSpreadsheet := false
	inTable := false
	tableDepth := 0
	selectedFound := false
	selectedIndex := -1
	sheetNames := make([]string, 0)
	inRow := false
	rowRepeat := 1
	curCells := make([]string, 0)
	curWidth := 0
	colPos := 0
	inCell := false
	inP := 0
	var cell odsCellState
	cell.reset()

	for {
		tok, err := dec.Token()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return tableResult{}, tableErr("table-read-failed", "表格解析失败："+err.Error(), nil)
		}
		switch t := tok.(type) {
		case xml.StartElement:
			local := t.Name.Local
			if !inSpreadsheet {
				if local == "spreadsheet" {
					inSpreadsheet = true
				}
				continue
			}
			if !inTable {
				if local != "table" {
					continue
				}
				tableName := attrValue(t, "name")
				sheetNames = append(sheetNames, tableName)
				want := wantedSheet
				if want == "" {
					want = sheetNames[0]
				}
				if tableName == want && !selectedFound {
					selectedFound = true
					selectedIndex = len(sheetNames) - 1
					inTable = true
					tableDepth = 1
					b = newTableBuilder()
					continue
				}
				if err := dec.Skip(); err != nil {
					return tableResult{}, tableErr("table-read-failed", "表格解析失败："+err.Error(), nil)
				}
				continue
			}
			tableDepth++
			switch local {
			case "table-row":
				inRow = true
				rowRepeat = parseODSRepeat(attrValue(t, "number-rows-repeated"))
				curCells = curCells[:0]
				curWidth = 0
				colPos = 0
			case "table-cell", "covered-table-cell":
				if !inRow {
					continue
				}
				inCell = true
				inP = 0
				cell.reset()
				cell.covered = local == "covered-table-cell"
				cell.valueType = attrValue(t, "value-type")
				cell.value = attrValue(t, "value")
				cell.dateValue = attrValue(t, "date-value")
				cell.timeValue = attrValue(t, "time-value")
				cell.booleanValue = attrValue(t, "boolean-value")
				cell.stringValue = attrValue(t, "string-value")
				cell.repeat = parseODSRepeat(attrValue(t, "number-columns-repeated"))
			case "p", "h":
				if inCell {
					if inP > 0 {
						cell.text.WriteByte('\n')
					}
					inP++
				}
			case "s":
				if inCell {
					cnt := 1
					if raw := attrValue(t, "c"); raw != "" {
						if v, err := strconv.Atoi(raw); err == nil && v > 0 && v < 10000 {
							cnt = v
						}
					}
					for i := 0; i < cnt; i++ {
						cell.text.WriteByte(' ')
					}
				}
			case "tab":
				if inCell {
					cell.text.WriteByte('\t')
				}
			case "line-break":
				if inCell {
					cell.text.WriteByte('\n')
				}
			}
		case xml.CharData:
			if inCell && inP > 0 {
				cell.text.Write(t)
			}
		case xml.EndElement:
			local := t.Name.Local
			if !inSpreadsheet {
				continue
			}
			if inTable {
				if local == "table" && tableDepth == 1 {
					inTable = false
					tableDepth = 0
					if !selectedFound {
						selectedFound = true
						selectedIndex = len(sheetNames) - 1
					}
					continue
				}
				tableDepth--
				switch local {
				case "p", "h":
					if inP > 0 {
						inP--
					}
				case "table-cell", "covered-table-cell":
					if !inCell {
						continue
					}
					val := cell.displayValue()
					rep := cell.repeat
					if rep < 1 {
						rep = 1
					}
					if val != "" {
						if colPos < tableMaxCols {
							end := addCount(colPos, rep)
							if end > tableMaxCols {
								end = tableMaxCols
							}
							for len(curCells) < end {
								curCells = append(curCells, "")
							}
							for j := colPos; j < end; j++ {
								curCells[j] = val
							}
						}
						curWidth = addCount(colPos, rep)
					}
					colPos = addCount(colPos, rep)
					inCell = false
					inP = 0
					cell.reset()
				case "table-row":
					if !inRow {
						continue
					}
					if curWidth > 0 {
						b.AddRepeatedRow(curCells, curWidth, rowRepeat)
					} else {
						b.AddBlankRows(rowRepeat)
					}
					inRow = false
					rowRepeat = 1
					curCells = curCells[:0]
					curWidth = 0
					colPos = 0
				}
				continue
			}
			if local == "spreadsheet" {
				inSpreadsheet = false
			}
		}
	}
	if !selectedFound {
		if wantedSheet != "" {
			return tableResult{}, tableErr("no-such-sheet", fmt.Sprintf("表格里没有名为「%s」的工作表", wantedSheet), map[string]any{"sheets": sheetNames})
		}
		return tableResult{}, tableErr("table-read-failed", "这个表格里没有工作表", map[string]any{"sheets": sheetNames})
	}
	// ODS 里可能把 1M 行空行铺在尾部；builder 已丢弃尾部空行，totalRows 以实际数据行为准。
	return b.Result(sheetNames[selectedIndex], sheetNames), nil
}
