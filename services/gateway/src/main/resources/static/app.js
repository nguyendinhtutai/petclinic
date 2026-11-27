const $ = (selector, parent = document) => parent.querySelector(selector);
const form = (id) => $("#" + id);
const notice = $("#notice");
const dashboard = $("#dashboard");
const loginScreen = $("#login-screen");
const loginNotice = $("#login-notice");
const storefront = $("#storefront");
const customerScreen = $("#customer-dashboard");
const shopStatus = $("#shop-status");
const currency = new Intl.NumberFormat("vi-VN", { style: "currency", currency: "VND" });
const clock = new Intl.DateTimeFormat("vi-VN", { hour: "2-digit", minute: "2-digit", timeZone: "Asia/Ho_Chi_Minh" });
let session;
let loginRole = "CUSTOMER";
let registering = false;
let calendarVersion = 0;
let petVersion = 0;
let appointmentVersion = 0;
let invoiceVersion = 0;
let customerPet;
let customerVets = [];
let appointmentNames = { pets: new Map(), vets: new Map() };
let qrUrl;
let selectionVersion = 0;
let loadVersion = 0;
const billingPrices = new Map();
let pendingPaymentQr;
let paymentQrVersion = 0;

function element(tag, text, className) {
  const result = document.createElement(tag);
  if (text !== undefined) result.textContent = text;
  if (className) result.className = className;
  return result;
}

function message(text, error = false) {
  const target = loginScreen.open ? loginNotice
    : !customerScreen.hidden ? $("#customer-notice")
    : !shopStatus.hidden ? $("#shop-status-notice")
    : dashboard.hidden ? $("#store-notice") : notice;
  target.textContent = text;
  target.hidden = !text;
  target.dataset.error = String(error);
}

async function api(path, { method = "GET", body, binary = false } = {}) {
  const headers = {};
  if (body !== undefined) headers["Content-Type"] = body instanceof Blob ? body.type : "application/json";
  if (session && method !== "GET" && method !== "HEAD") headers["X-CSRF-Token"] = session.csrfToken;
  const response = await fetch("/api" + path, {
    method, headers, credentials: "same-origin", cache: "no-store",
    body: body instanceof Blob || body === undefined ? body : JSON.stringify(body)
  });
  if (!response.ok) {
    const data = await response.json().catch(() => ({}));
    if (response.status === 401 && session && path !== "/auth/login") {
      session = undefined;
      dashboard.hidden = true;
      customerScreen.hidden = true;
      shopStatus.hidden = true;
      location.reload();
    }
    throw Object.assign(new Error(data.message || "Yêu cầu thất bại."), { status: response.status, code: data.error });
  }
  return binary ? response.blob() : response.status === 204 ? null : response.json();
}

function value(target, name) {
  return target.elements.namedItem(name).value;
}

function today() {
  return new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Ho_Chi_Minh" }).format(new Date());
}

const dateTime = new Intl.DateTimeFormat("vi-VN", {
  dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Ho_Chi_Minh"
});

function filters(target) {
  return new URLSearchParams([...new FormData(target)].filter(([, entry]) => entry));
}

function options(select, values, label, placeholder = "Chọn…") {
  const previous = select.value;
  select.replaceChildren(new Option(placeholder, ""));
  for (const item of values) select.add(new Option(label(item), item.id));
  if (values.some((item) => String(item.id) === previous)) select.value = previous;
}

function action(text, handler, css = "secondary") {
  const button = element("button", text, css);
  button.type = "button";
  button.addEventListener("click", () => run(handler, button));
  return button;
}

function records(target, data, row, empty = "Chưa có dữ liệu.") {
  target.replaceChildren();
  if (!data.length) target.append(element("p", empty));
  for (const item of data) {
    const card = element("div", undefined, "record");
    card.append(...row(item));
    target.append(card);
  }
}

async function run(task, button) {
  if (button) button.disabled = true;
  message("");
  try {
    await task();
  } catch (error) {
    message(error.message || "Không kết nối được với phòng khám.", true);
  } finally {
    if (button && !["book-button", "customer-book-button"].includes(button.id)) button.disabled = false;
  }
}

function onSubmit(id, handler) {
  form(id).addEventListener("submit", (event) => {
    event.preventDefault();
    run(() => handler(event.currentTarget || form(id)), event.submitter);
  });
}

async function loadOwners(q = "", expandedId) {
  const [all, found, types] = await Promise.all([
    api("/owners"), q ? api("/owners?q=" + encodeURIComponent(q)) : null, api("/pets/types")
  ]);
  records($("#owner-list"), found ?? all, (owner) => [ownerDisclosure(owner)], "Không tìm thấy chủ nuôi.");
  if (expandedId !== undefined) {
    const disclosure = $("#owner-" + expandedId);
    if (disclosure) {
      disclosure.open = true;
    }
  }
  options(form("pet-add").elements.ownerId, all, (owner) => owner.name);
  options(form("pet-add").elements.typeId, types, (type) => type.name);
}

async function openPet(code) {
  if (location.hash !== "#pets") {
    history.replaceState(null, "", "#pets");
    await navigate();
  }
  await showPet(code);
}

function ownerDisclosure(owner) {
  const disclosure = detailDisclosure("owner-details", [
    element("strong", owner.name), element("span", owner.phone + " · " + owner.address)
  ], (target) => showOwner(owner.id, target));
  disclosure.id = "owner-" + owner.id;
  return disclosure;
}

function detailDisclosure(group, summaryContent, render) {
  const disclosure = element("details", undefined, "record-disclosure");
  disclosure.setAttribute("name", group);
  const summary = element("summary", undefined, "owner-summary");
  const label = element("span", "Xem chi tiết", "owner-toggle");
  summary.append(...summaryContent, label);
  const target = element("div", undefined, "owner-detail");
  disclosure.append(summary, target);
  disclosure.addEventListener("toggle", () => {
    label.textContent = disclosure.open ? "Ẩn chi tiết" : "Xem chi tiết";
    if (disclosure.open && !target.dataset.state) {
      target.dataset.state = "loading";
      target.textContent = "Đang tải thông tin…";
      Promise.resolve().then(() => {
        target.replaceChildren();
        return render(target);
      }).then(() => {
        target.dataset.state = "ready";
      }).catch((error) => {
        delete target.dataset.state;
        target.textContent = (error.message || "Không tải được thông tin.") + " Hãy đóng và mở lại để thử lại.";
      });
    }
  });
  return disclosure;
}

async function showOwner(id, target) {
  const [owner, pets] = await Promise.all([api("/owners/" + id), api("/pets?ownerId=" + id)]);
  const editor = document.createElement("form");
  editor.className = "card";
  const fields = [["name", "Họ và tên", 120], ["phone", "Số điện thoại", 32], ["address", "Địa chỉ", 240]];
  for (const [name, title, limit] of fields) {
    const label = element("label", title);
    const input = document.createElement("input");
    Object.assign(input, { name, value: owner[name], maxLength: limit, required: true });
    if (name === "phone") input.type = "tel";
    label.append(input);
    editor.append(label);
  }
  const save = element("button", "Lưu thay đổi");
  editor.append(save);
  editor.addEventListener("submit", (event) => {
    event.preventDefault();
    run(async () => {
      await api("/owners/" + id, { method: "PUT", body: Object.fromEntries(new FormData(editor)) });
      const disclosure = target.closest("details");
      await loadOwners(value(form("owner-search"), "q"), disclosure.open ? id : undefined);
      message("Đã cập nhật chủ nuôi.");
    }, save);
  });
  const list = element("div", undefined, "records");
  records(list, pets, (pet) => [element("strong", pet.name), element("span", pet.petCode),
    action("Xem hồ sơ", () => openPet(pet.petCode))], "Chủ nuôi chưa có thú cưng.");
  const remove = action("Xóa chủ nuôi", async () => {
    if (!window.confirm("Xóa hồ sơ chủ nuôi " + owner.name + "?")) return;
    await api("/owners/" + id, { method: "DELETE" });
    await loadOwners(value(form("owner-search"), "q"));
    message("Đã xóa chủ nuôi.");
  });
  remove.disabled = pets.length > 0;
  target.replaceChildren(element("h2", owner.name + " · #" + owner.id), editor,
    element("h3", "Thú cưng"), list, remove);
  if (pets.length) target.append(element("p", "Hồ sơ còn thú cưng nên chưa thể xóa."));
}

async function loadVets() {
  records($("#vet-list"), await api("/vets"), (vet) => [
    element("strong", vet.name), element("span", vet.specialties.join(", "))
  ]);
}

async function showPet(code, inline) {
  const current = inline ? null : ++petVersion;
  const data = await api("/pet-details/" + encodeURIComponent(code.trim().toUpperCase()));
  if (!inline && current !== petVersion) return;
  const detail = inline ?? $("#pet-detail-content");
  const publicLink = element("a", "Mở hồ sơ công khai ↗");
  publicLink.href = "/pet/" + encodeURIComponent(data.pet.petCode);
  publicLink.target = "_blank";
  publicLink.rel = "noopener";
  const qr = element("div", undefined, "qr-preview");
  detail.replaceChildren(
    element("h2", data.pet.name + " · " + data.pet.petCode),
    element("h3", "Hồ sơ và chủ nuôi · AWS"),
    element("p", "Ngày sinh " + data.pet.birthDate + " · Hồ sơ #" + data.pet.id),
    element("p", data.owner.name + " · " + data.owner.phone + " · " + data.owner.address),
    publicLink, qr,
    element("h3", "Lịch sử khám · GCP")
  );
  if (!data.visitsAvailable) detail.append(element("p", "GCP đang gián đoạn. Bạn vẫn xem được hồ sơ và chủ nuôi trên AWS.", "warning"));
  else if (data.visits.length) {
    const list = element("ul");
    for (const visit of data.visits) list.append(element("li", visit.visitDate + " · " + visit.description));
    detail.append(list);
  } else detail.append(element("p", "Chưa có lượt khám."));
  detail.append(action("Ghi lượt khám mới", async () => {
    history.replaceState(null, "", "#visits");
    await navigate();
    form("visit-add").elements.petId.value = data.pet.id;
  }));
  if (!inline) {
    $("#pet-detail").hidden = false;
    $("#pet-detail").open = true;
    $("#pet-detail").scrollIntoView({ block: "nearest" });
  }
  try {
    const blob = await api("/pets/" + data.pet.petCode + "/qr", { binary: true });
    if (inline ? !inline.isConnected : current !== petVersion) return;
    const url = URL.createObjectURL(blob);
    const image = element("img");
    image.alt = "Mã QR hồ sơ " + data.pet.petCode;
    image.addEventListener("load", () => URL.revokeObjectURL(url), { once: true });
    image.addEventListener("error", () => URL.revokeObjectURL(url), { once: true });
    image.src = url;
    qr.append(image);
  } catch {
    if (inline || current === petVersion) qr.append(element("p", "Chưa tải được mã QR.", "warning"));
  }
}

async function loadPets() {
  records($("#pet-list"), await api("/pets"), (pet) => [
    detailDisclosure("pet-details", [element("strong", pet.name + " · " + pet.petCode)],
      (target) => showPet(pet.petCode, target))
  ]);
}

async function loadVisits() {
  const target = form("visit-add");
  const pets = await api("/pets");
  options(target.elements.petId, pets, (pet) => pet.name + " · " + pet.petCode);
  target.elements.visitDate.max = today();
  if (!target.elements.visitDate.value) target.elements.visitDate.value = today();
}

function invalidateSlots() {
  selectionVersion += 1;
  $("#slot-field").hidden = true;
  $("#slots").replaceChildren();
  $("#book-button").disabled = true;
}

async function appointmentHistory() {
  const current = ++appointmentVersion;
  const target = $("#appointment-list");
  const history = await api("/appointments?" + filters(form("appointment-filter")));
  if (current !== appointmentVersion) return;
  records(target, history, (booking) => {
    const entry = [element("strong", dateTime.format(new Date(booking.startTime))),
      element("span", (appointmentNames.pets.get(booking.petId) ?? "Thú cưng #" + booking.petId) + " · "
        + (appointmentNames.vets.get(booking.vetId) ?? "Bác sĩ #" + booking.vetId)),
      element("span", statuses[booking.status], "state")];
    const actions = element("div", undefined, "record-actions");
    const update = (status, label, result) => action(label, async () => {
      if (status === "CANCELLED" && !window.confirm("Hủy lịch hẹn này?")) return;
      await api("/appointments/" + booking.id, { method: "PATCH", body: { status } });
      invalidateSlots();
      await appointmentHistory();
      message(result);
    });
    if (booking.status === "BOOKED") actions.append(update("CONFIRMED", "Xác nhận", "Đã xác nhận lịch hẹn."));
    if (booking.status === "BOOKED" || booking.status === "CONFIRMED") {
      actions.append(update("CANCELLED", "Hủy lịch", "Đã hủy lịch hẹn."));
    }
    if (booking.status === "CONFIRMED") actions.append(update("COMPLETED", "Đã khám", "Đã cập nhật lịch hẹn."));
    entry.push(actions);
    if (booking.details) entry.push(detailDisclosure("shop-appointments", [], (target) => target.append(bookingDetails(booking.details))));
    return entry;
  }, "Không có lịch hẹn phù hợp.");
}

async function loadBooking() {
  const booking = form("booking");
  const [pets, vets] = await Promise.all([api("/pets"), api("/vets")]);
  options(booking.elements.petId, pets, (pet) => pet.name + " · " + pet.petCode);
  options(booking.elements.vetId, vets, (vet) => vet.name);
  options(form("appointment-filter").elements.vetId, vets, (vet) => vet.name, "Tất cả");
  appointmentNames = { pets: new Map(pets.map((pet) => [pet.id, pet.name])), vets: new Map(vets.map((vet) => [vet.id, vet.name])) };
  if (!booking.elements.date.value) booking.elements.date.value = today();
  invalidateSlots();
  await appointmentHistory();
}

async function slots() {
  const booking = form("booking");
  if (!booking.reportValidity()) return;
  const query = new URLSearchParams({ petId: value(booking, "petId"), vetId: value(booking, "vetId"), date: value(booking, "date") });
  const pending = ++selectionVersion;
  const values = await api("/appointments/available?" + query);
  if (pending !== selectionVersion) return;
  renderSlots(values, $("#slots"), $("#slot-field"), $("#book-button"));
}

function renderSlots(values, target, field, button) {
  target.replaceChildren();
  button.disabled = true;
  for (const item of values) {
    const label = element("label", undefined, "slot");
    const input = element("input");
    input.type = "radio";
    input.name = "startTime";
    input.value = item.startTime;
    input.disabled = !item.available;
    input.addEventListener("change", () => { button.disabled = false; });
    label.title = item.available ? "Còn trống" : "Đã có lịch";
    label.append(input, element("span", clock.format(new Date(item.startTime))));
    target.append(label);
  }
  field.hidden = false;
}

async function visitOptions() {
  const invoice = form("invoice");
  const pet = value(invoice, "petId");
  options(invoice.elements.visitId, [], () => "");
  if (!pet) return;
  const visits = await api("/visits?petId=" + pet);
  if (pet !== value(invoice, "petId")) return;
  options(invoice.elements.visitId, visits, (visit) => "#" + visit.id + " · " + visit.visitDate + " · " + visit.description);
}

function showTotal() {
  const total = Array.from($("#prices").querySelectorAll("input")).reduce(
    (sum, input) => sum + (Number(input.value) || 0) * Number(input.dataset.unitPrice), 0);
  $("#invoice-total").textContent = "Tổng dự kiến " + currency.format(total);
}

async function loadBilling() {
  const [pets, prices] = await Promise.all([api("/pets"), api("/prices")]);
  options(form("invoice").elements.petId, pets, (pet) => pet.name + " · " + pet.petCode);
  options(form("invoice-filter").elements.petId, pets, (pet) => pet.name + " · " + pet.petCode, "Tất cả");
  billingPrices.clear();
  for (const price of prices) billingPrices.set(price.id, price);
  $("#service-catalog").replaceChildren(...prices.map(servicePriceRow));
  renderPrices();
  $("#payment-qr-form").hidden = false;
  $("#payment-qr-edit").hidden = !session.administrator;
  await Promise.all([visitOptions(), loadInvoices(), loadPaymentQr()]);
}

function priceInput(target) {
  return { name: value(target, "name").trim(), unitPrice: Number(value(target, "unitPrice")) };
}

function servicePriceRow(price) {
  const row = element("tr");
  const nameCell = element("td");
  const amountCell = element("td");
  const edit = element("form");
  edit.id = "service-price-" + price.id;
  const name = element("input");
  name.name = "name";
  name.value = price.name;
  name.maxLength = 120;
  name.required = true;
  name.setAttribute("aria-label", "Tên dịch vụ " + price.name);
  const amount = element("input");
  amount.name = "unitPrice";
  amount.type = "number";
  amount.min = "0";
  amount.max = "1000000000";
  amount.step = "1";
  amount.value = price.unitPrice;
  amount.required = true;
  amount.setAttribute("form", edit.id);
  amount.setAttribute("aria-label", "Số tiền của " + price.name);
  const save = element("button", "Lưu", "secondary");
  save.type = "submit";
  save.setAttribute("form", edit.id);
  save.setAttribute("aria-label", "Lưu dịch vụ " + price.name);
  const status = element("p", "", "service-edit-status");
  status.setAttribute("role", "status");
  edit.addEventListener("submit", async (event) => {
    event.preventDefault();
    if (save.disabled) return;
    const input = priceInput(edit);
    save.disabled = true;
    name.readOnly = amount.readOnly = true;
    status.textContent = "";
    try {
      const updated = await api("/prices/" + price.id, { method: "PUT", body: input });
      billingPrices.set(updated.id, updated);
      renderPrices();
      name.value = updated.name;
      amount.value = updated.unitPrice;
      name.setAttribute("aria-label", "Tên dịch vụ " + updated.name);
      amount.setAttribute("aria-label", "Số tiền của " + updated.name);
      save.setAttribute("aria-label", "Lưu dịch vụ " + updated.name);
      status.textContent = "Đã lưu";
    } catch (error) {
      status.textContent = error.message;
    } finally {
      save.disabled = false;
      name.readOnly = amount.readOnly = false;
    }
  });
  edit.append(name);
  nameCell.append(edit);
  amountCell.append(amount, save, status);
  row.append(nameCell, amountCell);
  return row;
}

function renderPrices() {
  const target = $("#prices");
  const quantities = new Map([...target.querySelectorAll("input")].map((input) => [input.dataset.priceId, input.value]));
  target.replaceChildren();
  for (const price of billingPrices.values()) {
    const row = element("tr");
    const service = element("td");
    const label = element("label", undefined, "price-row");
    const input = element("input");
    input.type = "number";
    input.min = "0";
    input.max = "1000";
    input.value = quantities.get(String(price.id)) ?? "0";
    input.dataset.priceId = price.id;
    input.dataset.unitPrice = price.unitPrice;
    input.addEventListener("input", showTotal);
    input.setAttribute("aria-label", "Số lượng " + price.name);
    label.append(element("span", price.name), input);
    service.append(label);
    row.append(service, element("td", currency.format(price.unitPrice)));
    target.append(row);
  }
  showTotal();
}

function showQrPreview(img, blob) {
  img.parentElement.hidden = !blob;
  if (!blob) {
    img.removeAttribute("src");
    return;
  }
  const url = URL.createObjectURL(blob);
  const release = () => URL.revokeObjectURL(url);
  img.addEventListener("load", release, { once: true });
  img.addEventListener("error", release, { once: true });
  img.src = url;
}

async function loadPaymentQr() {
  const version = ++paymentQrVersion;
  const status = $("#payment-qr-status");
  try {
    const blob = await api("/shop/payment-qr", { binary: true });
    if (version !== paymentQrVersion) return;
    showQrPreview($("#payment-qr-current"), blob);
    status.textContent = "Mã QR đang dùng trên hóa đơn chưa thanh toán.";
  } catch (error) {
    if (version !== paymentQrVersion) return;
    showQrPreview($("#payment-qr-current"));
    status.textContent = error.status === 404 ? "Phòng khám chưa có mã QR thanh toán." : "Chưa tải được mã QR đang dùng.";
  }
}

function selectPaymentQr(file) {
  const valid = file && ["image/png", "image/jpeg"].includes(file.type) && file.size <= 512 * 1024;
  pendingPaymentQr = valid ? file : undefined;
  showQrPreview($("#payment-qr-pending"), pendingPaymentQr);
  $("#save-payment-qr").disabled = !pendingPaymentQr;
  if (file && !valid) throw new Error("Chọn ảnh QR PNG hoặc JPEG tối đa 512 KB.");
}

async function loadInvoices() {
  const current = ++invoiceVersion;
  const items = await api("/invoices?" + filters(form("invoice-filter")));
  if (current !== invoiceVersion) return;
  records($("#invoice-list"), items, (invoice) => [invoiceDisclosure(invoice)], "Không có hóa đơn phù hợp.");
}

function paymentState(invoice) {
  const status = element("span", invoice.paid ? "Đã thanh toán" : "Chưa thanh toán", "state payment-state");
  status.dataset.state = invoice.paid ? "up" : "down";
  return status;
}

function invoiceSummary(invoice) {
  return [element("strong", "#" + invoice.id + " · " + invoice.petName),
    element("span", dateTime.format(new Date(invoice.createdAt))), element("span", currency.format(invoice.total), "amount"),
    paymentState(invoice)];
}

function invoiceLines(items) {
  const wrapper = element("div", undefined, "table-scroll");
  const table = element("table", undefined, "invoice-lines");
  const headings = table.createTHead().insertRow();
  for (const title of ["Dịch vụ", "Số lượng", "Đơn giá", "Thành tiền"]) {
    const cell = element("th", title);
    cell.scope = "col";
    headings.append(cell);
  }
  const body = table.createTBody();
  for (const item of items) {
    const row = body.insertRow();
    for (const data of [item.name, item.quantity, currency.format(item.unitPrice), currency.format(item.lineTotal)]) {
      row.insertCell().textContent = data;
    }
  }
  wrapper.append(table);
  return wrapper;
}

function invoiceDisclosure(invoice, customerPath) {
  const path = (customerPath ?? "") + "/invoices/" + invoice.id;
  const disclosure = detailDisclosure(customerPath ? "customer-invoices" : "shop-invoices", invoiceSummary(invoice),
    async (target) => showInvoice(await api(path), target, Boolean(customerPath)));
  $("summary", disclosure).classList.add("invoice-summary");
  disclosure.dataset.invoiceId = invoice.id;
  return disclosure;
}

async function showInvoice(invoice, target = $("#invoice-result-content"), customer = false) {
  const path = "/invoices/" + invoice.id;
  target.replaceChildren(
    element("h2", "Hóa đơn #" + invoice.id),
    element("p", invoice.ownerName + " · " + invoice.petName),
    element("p", "Ngày lập " + dateTime.format(new Date(invoice.createdAt)) + " · Lượt khám #" + invoice.visitId),
    invoiceLines(invoice.items),
    element("p", "Tổng tiền " + currency.format(invoice.total)),
    paymentState(invoice)
  );
  if (target.id === "invoice-result-content") {
    $("#invoice-result").dataset.invoiceId = invoice.id;
    $("#invoice-result").hidden = false;
    $("#invoice-result").open = true;
    $("#invoice-result").scrollIntoView({ block: "nearest" });
  }
  if (customer) return;
  const actions = element("div", undefined, "invoice-actions");
  actions.append(
    action(invoice.paid ? "Đánh dấu chưa thanh toán" : "Xác nhận đã thanh toán", async () => {
      if (!window.confirm(invoice.paid ? "Chuyển hóa đơn về chưa thanh toán?" : "Xác nhận shop đã nhận đủ tiền?")) return;
      const updated = await api(path + "/payment", { method: "PATCH", body: { paid: !invoice.paid } });
      for (const row of document.querySelectorAll('[data-invoice-id="' + invoice.id + '"]')) {
        const state = row.querySelector(".payment-state");
        if (state) state.replaceWith(paymentState(updated));
        const panel = row.querySelector(".owner-detail");
        if (panel && panel !== target) {
          row.open = false;
          delete panel.dataset.state;
        }
      }
      const result = $("#invoice-result");
      if (result.dataset.invoiceId === String(invoice.id) && target.id !== "invoice-result-content") {
        result.hidden = true;
        result.open = false;
      }
      await showInvoice(updated, target);
      message("Đã cập nhật trạng thái thanh toán.");
    }),
    action("Tải PDF", async () => {
      const blob = await api(path + "/pdf", { binary: true });
      const url = URL.createObjectURL(blob);
      const link = element("a");
      link.href = url;
      link.download = "hoa-don-" + invoice.id + ".pdf";
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    })
  );
  target.append(actions);
  if (invoice.paid) return;
  try {
    const blob = await api("/shop/payment-qr", { binary: true });
    if (!target.isConnected || !target.contains(actions)) return;
    const img = element("img");
    img.alt = "Mã QR chuyển khoản của phòng khám";
    const url = URL.createObjectURL(blob);
    const release = () => URL.revokeObjectURL(url);
    img.addEventListener("load", release, { once: true });
    img.addEventListener("error", release, { once: true });
    img.src = url;
    const qr = element("div", undefined, "qr-preview");
    qr.append(img, element("p", "Nội dung chuyển khoản PETCLINIC " + invoice.id));
    target.append(qr);
  } catch (error) {
    if (target.isConnected && target.contains(actions)) target.append(element("p",
      error.status === 404 ? "Shop chưa cài mã QR thanh toán." : "Chưa tải được mã QR thanh toán."));
  }
}

const statuses = { BOOKED: "Chờ xác nhận", CONFIRMED: "Đã xác nhận", CANCELLED: "Đã hủy", COMPLETED: "Đã khám" };

async function loadOverview() {
  const metrics = [
    ["appointments", "/appointments?date=" + today(), (items) => items.filter((item) => item.status !== "CANCELLED").length],
    ["pets", "/pets", (items) => items.length],
    ["invoices", "/invoices", (items) => items.length]
  ];
  await Promise.all([
    ...metrics.map(async ([name, path, count]) => {
      const target = $("#metric-" + name);
      target.textContent = "…";
      try { target.textContent = count(await api(path)); }
      catch { target.textContent = "—"; }
    }),
    ...["aws", "gcp"].map(async (cloud) => {
      const target = $("#health-" + cloud);
      target.textContent = "Đang kiểm tra";
      delete target.dataset.state;
      let healthy = false;
      try { healthy = (await api("/system/health/" + cloud)).status === "UP"; }
      catch { /* Dịch vụ hoặc đường kết nối hiện không phản hồi. */ }
      target.dataset.state = healthy ? "up" : "down";
      target.textContent = healthy ? "Hoạt động" : "Gián đoạn";
    })
  ]);
}

async function loadCustomerPetTypes() {
  const target = form("customer-pet-add");
  target.elements.birthDate.max = today();
  const types = await api("/customer/pet-types");
  options(target.elements.typeId, types, (type) => type.name);
  $("#customer-save-pet").disabled = types.length === 0;
}

async function loadCustomerPets(preferredCode) {
  const pets = await api("/customer/pets");
  records($("#customer-pets"), pets, (pet) => [
    element("strong", pet.name),
    element("span", pet.petCode + " · Ngày sinh " + pet.birthDate),
    action("Đặt lịch và xem hồ sơ", () => toggleCustomerPet(pet))
  ], "Bạn chưa có thú cưng. Thêm hồ sơ để đặt lịch khám.");
  $("#customer-add-pet").open = pets.length === 0;
  const selected = pets.find((pet) => pet.petCode === preferredCode) ?? pets[0];
  if (selected) await showCustomerPet(selected);
}

async function toggleCustomerPet(pet) {
  if (customerPet !== pet) return showCustomerPet(pet);
  customerPet = undefined;
  resetCustomerSlots();
  $("#customer-appointments").hidden = true;
  $("#customer-invoices").hidden = true;
}

function customerPath() {
  return "/customer/pets/" + encodeURIComponent(customerPet.petCode);
}

function resetCustomerSlots() {
  calendarVersion++;
  $("#customer-slot-field").hidden = true;
  $("#customer-slots").replaceChildren();
  $("#customer-book-button").disabled = true;
}

function selectCustomerVets() {
  const booking = form("customer-booking");
  const vets = booking.elements.specialty.value === "Phẫu thuật"
    ? customerVets.filter((vet) => vet.specialties.includes("Ngoại khoa"))
    : customerVets;
  options(booking.elements.vetId, vets, (vet) => vet.name);
}

function bookingDetails(details) {
  const data = element("dl", undefined, "booking-details");
  for (const [label, value] of [["Dịch vụ", details.specialty], ["Chủ nuôi", details.ownerName],
    ["Số điện thoại", details.contactPhone], ["Giống vật nuôi", details.petBreed], ["Tình trạng", details.petCondition]]) {
    data.append(element("dt", label), element("dd", value));
  }
  return data;
}

async function customerHistory() {
  const pet = customerPet;
  const path = customerPath() + "/appointments";
  const appointments = await api(path);
  if (pet !== customerPet) return;
  records($("#customer-calendar"), appointments, (item) => {
    const row = [element("strong", dateTime.format(new Date(item.startTime))),
      element("span", statuses[item.status] ?? item.status, "state")];
    const actions = element("div", undefined, "record-actions");
    if (item.status === "BOOKED" || item.status === "CONFIRMED") {
      actions.append(action("Hủy lịch", async () => {
        if (!window.confirm("Hủy lịch khám của " + pet.name + "?")) return;
        await api(path + "/" + item.id, { method: "PATCH" });
        if (pet === customerPet) {
          resetCustomerSlots();
          await customerHistory().catch((error) => {
            if (pet === customerPet) $("#customer-calendar").textContent = error.message;
          });
        }
        message("Đã hủy lịch khám.");
      }));
    }
    row.push(actions);
    if (item.details) row.push(detailDisclosure("customer-appointments", [], (target) => target.append(bookingDetails(item.details))));
    return row;
  }, "Thú cưng chưa có lịch khám.");
}

async function showCustomerPet(pet) {
  customerPet = pet;
  resetCustomerSlots();
  const path = customerPath();
  const booking = form("customer-booking");
  booking.elements.petBreed.value = "";
  booking.elements.petCondition.value = "";
  booking.elements.date.min = today();
  selectCustomerVets();
  booking.elements.date.value = today();
  $("#customer-calendar-title").textContent = pet.name + " · " + pet.petCode;
  $("#customer-calendar").textContent = "Đang tải lịch hẹn…";
  $("#customer-invoice-list").textContent = "Đang tải hóa đơn…";
  $("#customer-appointments").hidden = false;
  $("#customer-invoices").hidden = false;
  await Promise.all([
    api("/customer/vets").then((vets) => {
      if (pet === customerPet) {
        customerVets = vets;
        selectCustomerVets();
      }
    }),
    customerHistory().catch((error) => {
      if (pet === customerPet) $("#customer-calendar").textContent = error.message;
    }),
    api(path + "/invoices").then((invoices) => {
      if (pet === customerPet) records($("#customer-invoice-list"), invoices, (invoice) => [invoiceDisclosure(invoice, path)],
        "Thú cưng chưa có hóa đơn.");
    }).catch((error) => {
      if (pet === customerPet) $("#customer-invoice-list").textContent = error.message;
    })
  ]);
}

async function customerSlots() {
  const booking = form("customer-booking");
  for (const field of ["specialty", "vetId", "date"]) {
    if (!booking.elements[field].reportValidity()) return;
  }
  resetCustomerSlots();
  const pending = calendarVersion;
  const params = new URLSearchParams({ vetId: value(booking, "vetId"), date: value(booking, "date") });
  const available = await api(customerPath() + "/appointments/available?" + params);
  if (pending === calendarVersion) {
    const upcoming = available.filter((slot) => new Date(slot.startTime).getTime() > Date.now());
    const target = $("#customer-slots");
    const field = $("#customer-slot-field");
    renderSlots(upcoming, target, field, $("#customer-book-button"));
    if (!upcoming.some((slot) => slot.available)) target.append(element("p", "Ngày này không còn khung giờ trống."));
  }
}

async function loadShopReviews() {
  const shops = await api("/auth/pending-shops");
  records($("#shop-list"), shops, (shop) => [
    element("strong", shop.displayName),
    element("span", shop.username),
    action("Duyệt", async () => {
      if (!window.confirm("Cấp quyền quản lý phòng khám cho " + shop.displayName + "?")) return;
      await api("/auth/pending-shops/" + encodeURIComponent(shop.username), { method: "POST" });
      await loadShopReviews();
      message("Đã duyệt tài khoản shop.");
    })
  ], "Chưa có yêu cầu đăng ký.");
}

const views = { home: loadOverview, owners: loadOwners, vets: loadVets, pets: loadPets, visits: loadVisits, appointments: loadBooking,
  billing: loadBilling, "shop-review": loadShopReviews };

async function navigate() {
  if (dashboard.hidden) return;
  const anchor = location.hash.slice(1);
  const name = Object.hasOwn(views, anchor) && (anchor !== "shop-review" || session.administrator) ? anchor : "home";
  const current = ++loadVersion;
  for (const section of document.querySelectorAll(".panel")) section.hidden = section.id !== name;
  for (const link of dashboard.querySelectorAll("nav a")) {
    if (link.hash === "#" + name) link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  }
  message("");
  try {
    await views[name]();
  } catch (error) {
    if (current === loadVersion) message(error.message, true);
  }
}

async function enterDashboard(identity) {
  session = identity;
  if (loginScreen.open) loginScreen.close();
  storefront.hidden = true;
  $("#public-nav").hidden = true;
  customerScreen.hidden = identity.role !== "CUSTOMER";
  shopStatus.hidden = identity.role !== "SHOP" || identity.approved;
  dashboard.hidden = identity.role !== "SHOP" || !identity.approved;
  $("#shop-review-link").hidden = !identity.administrator;
  $(".brand").href = dashboard.hidden ? "#" : "#home";
  form("logout-form").hidden = false;
  $("#staff-name").textContent = identity.username;
  if (!customerScreen.hidden) await run(() => Promise.all([
    loadCustomerPetTypes(), loadCustomerPets(), loadCustomerContact()
  ]));
  if (!dashboard.hidden) await navigate();
}

async function restoreSession() {
  try {
    await enterDashboard(await api("/auth/session"));
  } catch (error) {
    if (error.status !== 401) message("Không thể kiểm tra phiên. Bạn có thể thử đăng nhập.", true);
  }
}

function loginMode(registration) {
  registering = registration;
  const shop = loginRole === "SHOP";
  const signup = shop ? "Đăng ký shop" : "Tạo tài khoản người dùng";
  const signin = shop ? "Đăng nhập shop" : "Đăng nhập người dùng";
  $("#login-title").textContent = registration ? signup : signin;
  $("#login-hint").textContent = shop ? "Quản lý hồ sơ, lịch hẹn và hóa đơn của phòng khám."
    : "Xem thú cưng và lịch khám của bạn.";
  $("#login-submit").textContent = registration ? signup : "Đăng nhập";
  $("#toggle-registration").textContent = registration ? "Đã có tài khoản? Đăng nhập" : signup;
  const target = form("login-form");
  target.elements.password.autocomplete = registration ? "new-password" : "current-password";
  target.elements.password.minLength = registration ? 12 : 0;
  target.elements.password.placeholder = registration ? "Ít nhất 12 ký tự" : "";
  if (registration) target.elements.username.pattern = "[a-zA-Z0-9][a-zA-Z0-9._\\-]{2,79}";
  else target.elements.username.removeAttribute("pattern");
  $("#registration-fields").hidden = !registration;
  $("#registration-name-label span").textContent = shop ? "Tên shop" : "Họ và tên";
  target.elements.displayName.required = registration;
  for (const label of target.querySelectorAll("[data-customer-field]")) {
    label.hidden = shop;
    label.querySelector("input").required = registration && !shop;
  }
  loginNotice.hidden = true;
}

for (const button of document.querySelectorAll("[data-login-role]")) {
  button.addEventListener("click", () => {
    loginRole = button.dataset.loginRole;
    if (loginRole === "CUSTOMER") {
      form("customer-booking").elements.specialty.value = button.dataset.specialty ?? "";
    }
    form("login-form").reset();
    loginMode(false);
    loginScreen.showModal();
    $("#login-username").focus();
  });
}
$("#close-login").addEventListener("click", () => loginScreen.close());
$("#toggle-registration").addEventListener("click", () => loginMode(!registering));
loginScreen.addEventListener("close", () => form("login-form").reset());

onSubmit("login-form", async (target) => {
  const body = { role: loginRole, username: value(target, "username").trim(), password: value(target, "password") };
  try {
    if (registering) {
      body.displayName = value(target, "displayName").trim();
      if (loginRole === "CUSTOMER") {
        body.phone = value(target, "phone").trim();
        body.address = value(target, "address").trim();
      }
      await api("/auth/register", { method: "POST", body });
      loginMode(false);
      message(loginRole === "SHOP" ? "Đã gửi đăng ký shop. Bạn có thể đăng nhập để xem trạng thái."
        : "Đã tạo tài khoản. Bạn có thể đăng nhập ngay.");
      $("#login-password").focus();
    } else {
      await enterDashboard(await api("/auth/login", { method: "POST", body }));
    }
  } finally {
    target.elements.password.value = "";
  }
});
onSubmit("logout-form", async () => {
  await api("/auth/logout", { method: "POST" });
  history.replaceState(null, "", location.pathname + location.search);
  location.reload();
});
onSubmit("owner-search", (target) => loadOwners(value(target, "q")));
onSubmit("owner-add", async (target) => {
  await api("/owners", { method: "POST", body: Object.fromEntries(new FormData(target)) });
  target.reset();
  await loadOwners(value(form("owner-search"), "q").trim());
  message("Đã thêm chủ nuôi.");
});
onSubmit("pet-add", async (target) => {
  const data = Object.fromEntries(new FormData(target));
  data.typeId = Number(data.typeId);
  data.ownerId = Number(data.ownerId);
  const pet = await api("/pets", { method: "POST", body: data });
  target.reset();
  const result = $("#pet-qr");
  result.replaceChildren(element("h2", "Đã thêm " + pet.name), element("p", "Mã thú cưng " + pet.petCode));
  result.hidden = false;
  const image = element("img");
  image.alt = "Mã QR của " + pet.name;
  const blob = await api("/pets/" + pet.petCode + "/qr", { binary: true });
  if (qrUrl) URL.revokeObjectURL(qrUrl);
  qrUrl = URL.createObjectURL(blob);
  image.src = qrUrl;
  result.append(image);
});
onSubmit("pet-search", (target) => showPet(value(target, "code")));
onSubmit("visit-add", async (target) => {
  const payload = Object.fromEntries(new FormData(target));
  payload.petId = Number(payload.petId);
  payload.description = payload.description.trim();
  const visit = await api("/visits", { method: "POST", body: payload });
  target.elements.description.value = "";
  const result = $("#visit-result");
  result.replaceChildren(element("h2", "Đã lưu lượt khám #" + visit.id),
    element("p", visit.visitDate + " · " + visit.description),
    action("Lập hóa đơn cho lượt khám", async () => {
      history.replaceState(null, "", "#billing");
      await navigate();
      form("invoice").elements.petId.value = String(visit.petId);
      await visitOptions();
      form("invoice").elements.visitId.value = String(visit.id);
      form("invoice").scrollIntoView({ block: "nearest" });
    }));
  result.hidden = false;
  message("Đã lưu lượt khám trên GCP.");
});
onSubmit("appointment-filter", appointmentHistory);
onSubmit("invoice-filter", loadInvoices);
onSubmit("service-add", async (target) => {
  const added = await api("/prices", { method: "POST", body: priceInput(target) });
  target.reset();
  billingPrices.set(added.id, added);
  $("#service-catalog").append(servicePriceRow(added));
  renderPrices();
  message("Đã thêm dịch vụ vào bảng giá.");
});
const paymentQrForm = form("payment-qr-form");
paymentQrForm.elements.image.addEventListener("change", () => run(() => selectPaymentQr(paymentQrForm.elements.image.files[0])));
$("#payment-qr-paste").addEventListener("paste", (event) => {
  event.preventDefault();
  const image = [...event.clipboardData.files].find((file) => file.type.startsWith("image/"));
  paymentQrForm.elements.image.value = "";
  run(() => {
    selectPaymentQr(image);
    if (!image) throw new Error("Hãy sao chép ảnh QR rồi dán vào ô này.");
  });
});
paymentQrForm.addEventListener("submit", (event) => {
  event.preventDefault();
  const edit = $("#payment-qr-edit");
  if (edit.hidden || edit.disabled || !pendingPaymentQr) return;
  if (!window.confirm("Dùng ảnh này làm mã QR chuyển khoản của phòng khám?")) return;
  run(async () => {
    edit.disabled = true;
    try {
      await api("/shop/payment-qr", { method: "PUT", body: pendingPaymentQr });
      paymentQrForm.reset();
      selectPaymentQr();
      await Promise.all([loadInvoices(), loadPaymentQr()]);
      $("#invoice-result").hidden = true;
      message("Đã lưu mã QR thanh toán.");
    } finally {
      edit.disabled = false;
    }
  });
});
$("#refresh-overview").addEventListener("click", () => run(loadOverview, $("#refresh-overview")));
$("#load-slots").addEventListener("click", () => run(slots, $("#load-slots")));
form("booking").addEventListener("change", (event) => {
  if (event.target.name === "startTime") return;
  invalidateSlots();
});
onSubmit("booking", async (target) => {
  const startTime = value(target, "startTime");
  if (!startTime) return;
  try {
    await api("/appointments", { method: "POST", body: {
      petId: Number(value(target, "petId")), vetId: Number(value(target, "vetId")), startTime
    } });
    message("Đã đặt lịch thành công.");
    await Promise.allSettled([slots(), appointmentHistory()]);
  } catch (error) {
    if (error.code === "SLOT_CONFLICT") {
      invalidateSlots();
      await slots().catch(() => invalidateSlots());
    }
    else $("#book-button").disabled = false;
    throw error;
  }
});
$("#customer-load-slots").addEventListener("click", () => run(customerSlots, $("#customer-load-slots")));
onSubmit("customer-pet-add", async (target) => {
  const body = { name: value(target, "name").trim(), birthDate: value(target, "birthDate"), typeId: Number(value(target, "typeId")) };
  const added = await api("/customer/pets", { method: "POST", body });
  target.reset();
  $("#customer-add-pet").open = false;
  await loadCustomerPets(added.petCode).catch(() => {
    message("Đã lưu thú cưng. Tải lại trang nếu chưa thấy hồ sơ mới.");
  });
  if (customerPet?.petCode === added.petCode) {
    message("Đã thêm " + added.name + ". Bạn có thể đặt lịch khám ngay.");
  }
});
form("customer-booking").addEventListener("change", (event) => {
  if (event.target.name === "specialty") selectCustomerVets();
  if (["specialty", "vetId", "date"].includes(event.target.name)) resetCustomerSlots();
});

async function loadCustomerContact() {
  const contact = await api("/customer/contact");
  const booking = form("customer-booking");
  if (!booking.elements.ownerName.value) booking.elements.ownerName.value = contact.name;
  if (!booking.elements.contactPhone.value) booking.elements.contactPhone.value = contact.phone;
}

onSubmit("customer-booking", async (target) => {
  const startTime = value(target, "startTime");
  if (!startTime) return;
  const pet = customerPet;
  try {
    const details = Object.fromEntries(["ownerName", "contactPhone", "petBreed", "specialty", "petCondition"]
      .map((field) => [field, value(target, field).trim()]));
    await api(customerPath() + "/appointments", {
      method: "POST", body: { vetId: Number(value(target, "vetId")), startTime, details }
    });
    message("Đã đặt lịch thành công. Phòng khám sẽ xác nhận lịch hẹn.");
    if (pet === customerPet) {
      target.elements.petCondition.value = "";
      resetCustomerSlots();
      await Promise.allSettled([customerSlots(), customerHistory()]);
    }
  } catch (error) {
    if (pet === customerPet) {
      if (error.code === "SLOT_CONFLICT") {
        resetCustomerSlots();
        await customerSlots().catch(resetCustomerSlots);
      } else $("#customer-book-button").disabled = false;
    }
    throw error;
  }
});
form("invoice").elements.petId.addEventListener("change", () => run(visitOptions));
onSubmit("invoice", async (target) => {
  const items = Array.from($("#prices").querySelectorAll("input"))
    .map((input) => ({ priceId: Number(input.dataset.priceId), quantity: Number(input.value) }))
    .filter((item) => item.quantity > 0);
  if (!items.length) throw new Error("Chọn số lượng cho ít nhất một dịch vụ.");
  await showInvoice(await api("/invoices", { method: "POST", body: { visitId: Number(value(target, "visitId")), items } }));
  message("Đã lập hóa đơn.");
  await Promise.allSettled([loadInvoices()]);
});
onSubmit("invoice-find", async (target) => showInvoice(await api("/invoices/" + value(target, "id"))));
window.addEventListener("hashchange", navigate);
window.addEventListener("pageshow", (event) => {
  if (event.persisted && session) location.reload();
});
restoreSession();
