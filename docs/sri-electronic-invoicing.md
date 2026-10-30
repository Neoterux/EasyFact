# SRI electronic invoicing — technical reference

Working notes on Ecuador's SRI electronic receipt ("comprobante electrónico")
scheme, as it applies to this project.

> **Status of this document.** Everything here is a working summary, not a
> specification. The authoritative source is the SRI's *Ficha Técnica de
> Comprobantes Electrónicos* and the published XSD schemas. Where this
> document and the SRI disagree, the SRI is right — fix this document.
>
> **Revision history.** First written from a mix of knowledge and third-party
> sources. Subsequently corrected against the **official Ficha Técnica
> Offline v2.34 (27/07/2026)** read in full, plus SRI Resolutions
> NAC-DGERCGC25-00000014 and NAC-DGERCGC25-00000017. Statements sourced from
> the Ficha are marked **[Ficha v2.34]**. Anything still unconfirmed is marked
> **UNVERIFIED** and must be verified before code depends on it.
>
> Where vendor blogs and the Ficha disagree, the Ficha wins. Several widely
> circulated third-party error tables were found to contradict it.

---

## 1. Document types

| Code | Document |
| --- | --- |
| `01` | Factura |
| `03` | Liquidación de compra de bienes y prestación de servicios |
| `04` | Nota de crédito |
| `05` | Nota de débito |
| `06` | Guía de remisión |
| `07` | Comprobante de retención |

This project issues `01` only. The model should not make that assumption
permanent — credit notes (`04`) are the first likely extension, since they are
how an issued invoice gets corrected.

## 2. Environments

| Value | Environment | Host |
| --- | --- | --- |
| `1` | Test / certification (*pruebas*) | `celcer.sri.gob.ec` |
| `2` | Production | `cel.sri.gob.ec` |

The environment code is embedded in the access key *and* sent in
`infoTributaria`. The two must agree, and both must match the host the
document is submitted to.

Documents issued in the test environment have **no legal validity**. The
environment must be activated in the issuer's SRI online account before
documents are accepted.

## 3. Emission type

| Value | Meaning |
| --- | --- |
| `1` | Normal — **the only value that exists** |

**[Ficha v2.34]** The offline scheme has only emission type `1`. Contingency
access keys were removed in specification v2.0. Any blog, tutorial or library
that describes contingency emission is describing a scheme that no longer
exists. Do not implement it.

## 4. Access key (`claveAcceso`)

49 numeric digits. It identifies the document, is printed on the RIDE, and is
the filename stem for the deliverables.

| Length | Field | Notes |
| --- | --- | --- |
| 8 | Issue date | `ddmmyyyy` |
| 2 | Document type | §1 |
| 13 | Issuer RUC | |
| 1 | Environment | §2 |
| 6 | Series | establishment (3) + emission point (3) |
| 9 | Sequential | zero-padded |
| 8 | Numeric code | issuer-defined — see below |
| 1 | Emission type | always `1` (§3) |
| 1 | Check digit | modulus 11 over the preceding 48 digits |

### Check digit — modulus 11

Weights `2,3,4,5,6,7` cycle right-to-left across the 48 digits. Sum the
products, take `11 - (sum mod 11)`. A result of `11` becomes `0`; a result of
`10` becomes `1`.

The `10 → 1` and `11 → 0` substitutions are the two most commonly
mis-implemented rules in the scheme. Both get an explicit unit test.

> **Trap.** The specification's own **Annex 3 sample access key carries an
> incorrect check digit** (verified by calculation). Spec samples cannot be
> used as golden test vectors without recomputing the digit first. Generate
> golden vectors by computation and cross-check with an independent
> implementation instead.

### Numeric code

The 8-digit numeric code is chosen by the issuer. Derive it deterministically
from **RUC + series + sequential + issue date only**.

**Never derive it from document content** (amounts, line items, customer).
After a rejection the SRI requires resubmission with the *same* access key and
sequential; if the numeric code depended on content, correcting the document
would change the key and make lawful resubmission impossible.

**The derivation `KeyDerivation.numericCode` uses.**

1. Build the ASCII material `ruc|estab+ptoEmi|sequential9|ddMMyyyy`: the issuer RUC, the
   establishment code immediately followed by the emission-point code, the sequential zero-padded to
   nine digits, and the issue date as `ddMMyyyy`, joined by `|`.
2. Hash it with SHA-256.
3. Read the whole 32-byte digest as an unsigned big integer, reduce it modulo 10^8
   (`mod(10^8)`), and left-pad the result with zeros to eight digits.

There is no salt, and no document content (amounts, lines, descriptions, customer) is an input:
`KeyDerivation.accessKey` accepts only the RUC, the environment, the series, the sequential and the
issue date. The key is persisted when the sequential is allocated and is **never recomputed** for an
existing row (D-11); the derivation is a convenience for that one moment, not a lookup.

Golden vector, all values synthetic, verified outside the JVM (`shasum -a 256`, then
`int(digest, 16) % 10**8` in Python) before it was pinned in `KeyDerivationTest`:

| Material | SHA-256 | Numeric code |
| --- | --- | --- |
| `9999999999001\|001003\|000990064\|27102026` | `e41d116a5d51a2a0705cdba42ca760d846813379c29b1b84e745eeba49efecc4` | `58844868` |

## 5. XML structure (factura)

**[Ficha v2.34]** Schema version **1.1.0** is appropriate for a plain invoice.

Top-level sections:

- `infoTributaria` — environment, emission type, legal name, trade name,
  issuer RUC, access key, document type code, establishment, emission point,
  sequential, head-office address, and regime legends where applicable.
- `infoFactura` — issue date, establishment address, buyer identification type
  and number, buyer legal name, totals, `totalConImpuestos`, and `pagos`
  (payment methods — **mandatory**).
- `detalles` — one `detalle` per line.
- `infoAdicional` — free-form name/value pairs. **Capped at 15 entries.**

### Mandatory fields that are easy to miss

- **`<contribuyenteRimpe>`** — the RIMPE regime legend. Exact text and
  position are specified in **Annex 22**. Required when the issuer is under
  that regime.
- **"RUC Proveedor" in `infoAdicional`** — introduced by **Annex 26**
  (Resolution NAC-DGERCGC26-00000027, July 2026) for issuers using
  third-party invoicing systems, mandatory 60 days after publication.
  **Determination (owner decision):** the application is self-distributed
  open-source software, so the issuer acts as its own software provider. Every
  invoice therefore carries one `infoAdicional` entry named `RUC Proveedor`
  whose value is the issuer's own RUC. There is no setting for it: it is
  written unconditionally, after the buyer's email, address and phone and
  before the template fields, and it counts toward the 15-entry cap. The
  determination is the owner's reading of the resolution, not an SRI ruling;
  the SRI's acceptance of the entry has not been observed (see the open
  questions below).

### Decimals

Monetary values carry two decimals. Quantities and unit prices may carry up to
six **under schema 1.1.0 specifically**.

The Ficha documents error **52 "Error en diferencias"** for totals that do not
reconcile, but **publishes no tolerance**. An earlier claim in this document
that a one-cent discrepancy is rejected was not found in the Ficha and has
been removed. Compute exactly with `BigDecimal` and HALF_UP; do not rely on an
assumed tolerance in either direction.

**The engine's rule (D-21, D-23).** `InvoiceCalculator` rounds `cantidad` and
`precioUnitario` to six decimals first, then takes the line base as
`round2(q x p)` from those rounded values, so the SRI's recomputation from what
it receives always agrees. Each line's IVA is `round2(base x rate)`. Each group
`totalImpuesto/valor` is `round2(sum of the bases at that code x rate)`,
computed independently of the per-line values, so the sum of the per-line IVA
and the group value may differ by a cent, as they do in the SRI's own free
invoicer (Ficha section 9.16). `importeTotal` is the sum of the bases plus the
group IVA values plus `propina`, which is always `0.00`. Bases, group bases and
`importeTotal` reconcile exactly; only the per-line sum against the group IVA is
allowed to differ. Every rounding is HALF_UP.

### Tax codes

**[Ficha v2.34]** `codigo` `2` is IVA. Current `codigoPorcentaje` values
include **0% = code `0`** and **15% = code `4`**. Historical codes remain
valid for past periods. Read the catalogue from the spec rather than
hardcoding a rate.

The engine's `IvaRateTable` transcribes Ficha Table 17 (p.30) as a plain
code-to-rate catalogue with **no effective dates** (owner decision 2026-10-28).
Historical codes stay listed. Code `8` (IVA diferenciado) has no fixed rate, so
the calculator refuses it rather than guessing, and any code not in the table is
refused as unknown.

Professional health services are generally zero-rated, which makes the 0% code
the sensible default for this project's users, but it is a configurable
template setting, not an assumption baked into code. Which code applies
(0%, Exento, or No objeto) is a **tax-advice question**, not an engineering
one — **UNVERIFIED**, and the user should confirm it with their accountant.

## 6. Signature — XAdES-BES

**[Ficha v2.34] — these are mandatory and non-obvious. Getting any of them
wrong costs days, because SRI returns only an opaque "Firma inválida".**

| Parameter | Required value |
| --- | --- |
| Signature algorithm | **RSA-SHA1** |
| Digest algorithm | **SHA-1** |
| Key size | **2048-bit** |
| Canonicalization | **Inclusive C14N** — `REC-xml-c14n-20010315` |
| Root element attribute | lowercase **`id="comprobante"`** |
| References | **three**: SignedProperties, the KeyInfo certificate, and `#comprobante` |

> **Do not modernise.** SHA-256 and exclusive C14N are the natural modern
> defaults and both are wrong here. SRI validates with its own library and
> will reject them.

Practical notes:

- Android does **not** ship `javax.xml.crypto.dsig`, and has no C14N
  implementation. The signature must be hand-built or come from a library
  that genuinely works on Android.
- **The bytes signed must be exactly the bytes transmitted.** Do not
  serialize, parse and re-serialize between signing and sending.
- Inclusive C14N makes **inherited namespaces** part of the signed octets —
  a frequent cause of silent signature failure.
- Watch the `BigInteger` modulus sign byte when encoding key material, and
  avoid `android.util.Base64.DEFAULT`, which inserts line breaks.
- `SigningTime` is checked against SRI's clock; device skew produces
  rejections (see §7).
- `java.security.KeyStore.getInstance("PKCS12")` may load the certificate
  without a third-party provider — **UNVERIFIED** for real Ecuadorian CA
  files on API 31+.
- **Certificate-dependent failures exist.** Issuer-DN encoding is one: a CA
  support page reports Java signers mishandling `organizationIdentifier`
  (OID 2.5.4.97) receiving error 39 (single-source, LOW-MEDIUM confidence).
  Key usage, the RUC embedded in the certificate, and OCSP/chain validation
  are also certificate-dependent. **A self-signed test certificate cannot
  surface any of these** — it remains the right tool for the inner
  development loop, but a spike with the real certificate against `celcer` is
  required to close the gap.

**What has been established, and how (as of 2026-10-28).** Everything below
was established offline. None of it is an SRI verdict.

- *The signer emits the mandatory parameter set.* The output uses RSA-SHA1,
  SHA-1 digests, inclusive C14N, `id="comprobante"` on the root and three
  references. Two independent verifiers accept it: the JDK's XML-DSig
  implementation for the XML-DSig layer, and xades4j, which reports the form as
  XAdES-BES. Both verifiers follow the public specifications; neither is the
  SRI's verifier.
- *The bytes signed are the bytes transmitted.* A test asserts that the
  submission payload is the signed octets, and a transport that re-serializes is
  committed as the case that must fail it. The digest covers the root element
  only, while the transmitted bytes carry the XML declaration. Whether the SRI
  accepts the declaration has not been observed.
- *The signer is byte-identical on Android.* On API 31, 34 and 37 emulators,
  signing with six synthetic certificates produced exactly the JVM's bytes,
  and the platform rendered the issuer names exactly as the JVM does. API 32
  and 33 and any physical device are unmeasured. On API 31 the platform keystore
  refuses the modern AES-256 PKCS#12 encoding; it opens the legacy one.
- *The writer covers `factura` 1.1.0.* Its unsigned output, including a fully
  populated document, validates against the published schema. That is the only
  evidence for the full coverage: no part of it has been put to the test
  environment, and the element set below is all that the first submission will
  carry.

**Status of the test-environment round trip (as of 2026-10-28): not yet run.**
No document built by this project has been submitted to the SRI. The run with
a real certificate against `celcer` is reserved for the repository owner once
the app is complete, so nothing in this section is an observation of SRI
behaviour. Until then the evidence for the signature is offline only: two
independent verifiers, the JDK's XML-DSig implementation and xades4j, accept
the signer's output as XAdES-BES, and the unsigned document validates against
the published `factura` 1.1.0 schema. Neither proves that the SRI accepts the
signature, and the certificate-dependent failures listed above can only
surface in that run. The issuer-name rendering that the SRI accepts is
therefore still unknown.

Element set prepared for the first test-environment submission — the probe
document carries exactly these element paths, in document order. This list
records what the probe document carried on the date above and is not updated
when the writer later emits more.

```
factura
factura/infoTributaria
factura/infoTributaria/ambiente
factura/infoTributaria/tipoEmision
factura/infoTributaria/razonSocial
factura/infoTributaria/nombreComercial
factura/infoTributaria/ruc
factura/infoTributaria/claveAcceso
factura/infoTributaria/codDoc
factura/infoTributaria/estab
factura/infoTributaria/ptoEmi
factura/infoTributaria/secuencial
factura/infoTributaria/dirMatriz
factura/infoFactura
factura/infoFactura/fechaEmision
factura/infoFactura/dirEstablecimiento
factura/infoFactura/obligadoContabilidad
factura/infoFactura/tipoIdentificacionComprador
factura/infoFactura/razonSocialComprador
factura/infoFactura/identificacionComprador
factura/infoFactura/totalSinImpuestos
factura/infoFactura/totalDescuento
factura/infoFactura/totalConImpuestos
factura/infoFactura/totalConImpuestos/totalImpuesto
factura/infoFactura/totalConImpuestos/totalImpuesto/codigo
factura/infoFactura/totalConImpuestos/totalImpuesto/codigoPorcentaje
factura/infoFactura/totalConImpuestos/totalImpuesto/baseImponible
factura/infoFactura/totalConImpuestos/totalImpuesto/valor
factura/infoFactura/propina
factura/infoFactura/importeTotal
factura/infoFactura/moneda
factura/infoFactura/pagos
factura/infoFactura/pagos/pago
factura/infoFactura/pagos/pago/formaPago
factura/infoFactura/pagos/pago/total
factura/detalles
factura/detalles/detalle
factura/detalles/detalle/codigoPrincipal
factura/detalles/detalle/descripcion
factura/detalles/detalle/cantidad
factura/detalles/detalle/precioUnitario
factura/detalles/detalle/descuento
factura/detalles/detalle/precioTotalSinImpuesto
factura/detalles/detalle/impuestos
factura/detalles/detalle/impuestos/impuesto
factura/detalles/detalle/impuestos/impuesto/codigo
factura/detalles/detalle/impuestos/impuesto/codigoPorcentaje
factura/detalles/detalle/impuestos/impuesto/tarifa
factura/detalles/detalle/impuestos/impuesto/baseImponible
factura/detalles/detalle/impuestos/impuesto/valor
```

Blocks not carried — the `factura` 1.1.0 elements the probe document leaves
out: `contribuyenteEspecial`, `agenteRetencion` and `contribuyenteRimpe` in
the tax header; `comercioExterior` and the other export fields,
`guiaRemision`, `direccionComprador`, `totalSubsidio`, the reimbursement
totals and `compensaciones` in the invoice header; `codigoAuxiliar`,
`unidadMedida`, `detallesAdicionales` and any tax line beyond the single one
in the line item; any `detalle` beyond the first; and `reembolsos`,
`retenciones`, `tipoNegociable`, `maquinaFiscal` and `infoAdicional` at the
document level. When the run happens, its verdict covers only the element set
above: a later rejection that names one of these blocks is a completeness
result, not a verdict on the signature.

## 7. Web services

SOAP, same paths on both hosts:

```
https://{host}/comprobantes-electronicos-ws/RecepcionComprobantesOffline?wsdl
https://{host}/comprobantes-electronicos-ws/AutorizacionComprobantesOffline?wsdl
```

| Service | Operation | Input | Output |
| --- | --- | --- | --- |
| Recepción | `validarComprobante` | base64 of the signed XML | `RECIBIDA` or `DEVUELTA` with messages |
| Autorización | `autorizacionComprobante` | access key | authorization state and messages |

### Response handling — more complex than it looks

**[Ficha v2.34]** The authorization state is **not** a closed set of
`AUTORIZADO` / `NO AUTORIZADO` / empty:

- **`RECHAZADO`** appears in the official sample even though the prose says
  `NO AUTORIZADO`. **Parse the state string leniently.**
- **One query can return several `<autorizacion>` elements.** Handle a list.
- **`ADVERTENCIA` messages accompany successful authorizations** (codes 60,
  59, 62, 68). In the test environment **every** AUTORIZADO carries warning
  60. A warning is not a failure — do not treat the presence of messages as
  rejection.
- **Errors 39, 52 and 58 arrive as `RECIBIDA` followed by `NO AUTORIZADO`**,
  not as `DEVUELTA`. Acceptance at reception proves nothing.
- `DEVUELTA` documents are **not stored** by SRI.

**Response shape — modelled, not observed.** The value-stripped envelopes in
`core/invoicing/src/test/resources/fixtures/sri/` (`structure-only-recepcion.xml`
and `structure-only-autorizacion.xml`) are modelled from this section and from
public SRI samples. No answer has been captured from the SRI. They keep element
names and nesting only. The SOAP wrapper names have not been checked against the
service WSDL, so the reader matches on local names. Reception-to-authorization
latency has not been measured either: the 24-hour figure below is the
specification's ceiling, not an observation.

### Timing and retry

- **[Ficha v2.34]** Authorization can take **up to 24 hours** after
  `RECIBIDA`. This is not a few seconds. Design the UI and the polling
  strategy around a day, not a spinner.
- Key error codes: **43** = access key already registered; **45** = sequential
  already registered; **50** = internal server error; **70** = key is in
  processing — **the Ficha says do not resend for up to 24 hours**.
- Before any resend, query `autorizacionComprobante` by key. Resend the
  **stored signed bytes**; never re-sign.
- Device clock skew causes "firma posterior a la actual". SRI servers use NTP.
  Issue dates must use a fixed **`America/Guayaquil`** clock.
- Submit in **ascending sequential order** — the Ficha (§9.18) requires
  chronological order.

> **Several widely circulated vendor error tables contradict the Ficha** on
> codes 35, 39, 43, 45, 50, 52, 60 and 70. Use the Ficha.

A full SOAP stack is unnecessary for two operations with fixed shapes. Build
the envelope as a string template and parse with `XmlPullParser` (on Android)
or a JAXP parser (in the JVM module).

## 7b. Regulatory changes effective 2026

Both confirmed from the primary resolution texts:

- **The four-business-day transmission grace was removed**, effective
  **2026-01-01** (Res. NAC-DGERCGC25-00000014, reformatory provision; date set
  by Res. 17 Art. 1(f)). Transmission is now required at the moment of
  generation. **Offline sign-and-queue-for-days is no longer lawful.**
  Backdating `fechaEmision` to a period end also risks error 65. The
  enforcement tolerance behind error 65 is **UNVERIFIED** — test it in
  `celcer`.
- **Online annulment of an authorized factura is possible only until the 7th
  of the following month** (Res. 14 Art. 3, reformed from day 10 by Res. 17).
  After that a nota de crédito is the only route. The 12-month NC ceiling was
  removed. **Consumidor final invoices can never be corrected by NC.**

## 8. Taxpayer lookup (RUC)

SRI's online console resolves taxpayer data through a public REST endpoint
that is **not announced or documented** as an API, but is reachable without
authentication:

```
GET https://srienlinea.sri.gob.ec/sri-catastro-sujeto-servicio-internet/rest/ConsolidadoContribuyente/obtenerPorNumerosRuc?&ruc=<13-digit-RUC>
```

Note the literal `?&` before `ruc` — that is how the console issues the
request, and it is reproduced here verbatim rather than tidied, because an
undocumented endpoint may be sensitive to the exact query string.

A companion establishments lookup exists under the same service root.

### Response shape

Verified against the live endpoint. A **JSON array**, one element per RUC
queried. Field names below are real; all values are placeholders.

```json
[
  {
    "numeroRuc": "9999999999001",
    "razonSocial": "TEST TAXPAYER S.A.",
    "estadoContribuyenteRuc": "ACTIVO",
    "actividadEconomicaPrincipal": "...",
    "tipoContribuyente": "SOCIEDAD",
    "regimen": "GENERAL",
    "categoria": null,
    "obligadoLlevarContabilidad": "SI",
    "agenteRetencion": "...",
    "contribuyenteEspecial": "...",
    "informacionFechasContribuyente": {
      "fechaInicioActividades": "...",
      "fechaCese": "",
      "fechaReinicioActividades": "",
      "fechaActualizacion": "..."
    },
    "representantesLegales": [
      { "identificacion": "...", "nombre": "..." }
    ],
    "motivoCancelacionSuspension": null,
    "contribuyenteFantasma": "NO",
    "transaccionesInexistente": "NO"
  }
]
```

What this means for the app:

- **`razonSocial` and `estadoContribuyenteRuc` are the payoff.** They prefill
  the customer's legal name and answer "is this RUC active?" — the two things
  worth looking up.
- **There is no address, phone or email in this response.** Those fields are
  manual entry, or come from the establishments endpoint. Do not design the
  customer form around the lookup filling it completely.
- `categoria` and `motivoCancelacionSuspension` are `null` for an ordinary
  active taxpayer, and `fechaCese` / `fechaReinicioActividades` are empty
  strings rather than absent or null. **Three different representations of
  "no value" appear in one payload** — parse every field as optional and
  normalize empty strings to null.
- `obligadoLlevarContabilidad`, `contribuyenteEspecial` and `regimen` are
  useful when the lookup is used on the *issuer's own* RUC during setup: they
  feed the legends the document must carry.
- `contribuyenteFantasma` and `transaccionesInexistente` flag a taxpayer SRI
  considers non-existent or fraudulent. Worth surfacing as a warning when
  adding a customer.
- `estadoContribuyenteRuc` is a string, not a boolean. Do not hardcode a
  closed set of values; show whatever SRI returns and treat anything other
  than the active value as "verify this".

### Access note

Direct `curl` from a sandboxed shell may time out against this host while the
same request succeeds from a normal client. Treat a timeout in a dev
environment as an environment problem, not evidence that the endpoint is
down.

**Undocumented and unsupported.** SRI publishes no contract for this
endpoint: no versioning promise, no deprecation notice, no stable response
schema. It can change or disappear without warning. Consequences for this
project:

- The lookup is a *convenience* that pre-fills a form. It is never a
  precondition for anything.
- Manual entry of every customer field must always be available and must
  never be harder to reach than the lookup.
- Failures are non-blocking and quiet: a lookup that breaks must never
  prevent an invoice from being issued, and must never produce an error
  dialog the user has to dismiss before continuing.
- Keep it behind a single interface with one implementation, so replacing or
  removing it is a one-file change.
- Parse defensively. Treat every field as optional; never assume a key exists.
- Do not log the response — it contains taxpayer identity data.

Identification types used on the buyer side: RUC (`04`), cédula (`05`),
pasaporte (`06`), *consumidor final* (`07`), and others for foreign buyers.
`07` has a fixed identification number of thirteen `9`s and an amount ceiling.

## 9. RIDE

The human-readable PDF representation of the authorized document. It must
carry the access key, the authorization number and date, the issuer and buyer
data, the line items, and the totals.

`android.graphics.pdf.PdfDocument` with a `Canvas` is sufficient and adds no
dependency. The access key is additionally rendered as a QR or barcode —
ZXing `core` alone covers generation.

## 10. File naming and delivery

- `<accessKey>.xml`
- `<accessKey>.pdf` — the RIDE

**This naming is a widely used convention, not an SRI rule.**

**The XML delivered to the customer should be the `<autorizacion>` envelope**
returned by the authorization service — which wraps the signed comprobante
together with the authorization number, date and state — not the bare signed
document.

**[Ficha §4.7]** The issuer is **obliged to email the receipt to the buyer**,
and Res. 14 additionally requires informing the receiver of status changes
such as an annulment. Since the app hands off to an external mail client it
cannot observe whether the message was actually sent, so it must track
delivery as a **separate status axis** from SRI status, with a
user-confirmed "sent" state and a resend action.

A `mailto:` URI cannot carry attachments. Delivery uses `ACTION_SEND_MULTIPLE`
with `FileProvider` URIs, `ClipData` set for permission grants, and attention
to how the file name reaches the mail client.

## 11. Open questions

Resolved by this revision: schema version (1.1.0), IVA catalogue, emission
types (only `1`), decimal scales.

This is the single list of open questions. Each is answered by observation, in a
later probe session against the `celcer` test environment or by the source named,
and must not be guessed at. Tick an item only with the date and the observation
that answered it.

**The signature and the submission**

- [ ] Does the SRI accept a document signed by this project's signer, and which
  `X509IssuerName` rendering does it accept?
- [ ] Is the submission accepted with the XML declaration present in the
  transmitted bytes, as the Ficha requires?
- [ ] Does the test environment accept a document carrying the blocks listed
  under "Blocks not carried" in section 6, none of which any submission has yet
  exercised?
- [ ] Do the SOAP wrapper element names in the modelled response fixtures match
  the service WSDL?

**Test-environment behaviour**

- [ ] Where do errors 39 and 52 surface (reception or authorization), and what is
  the reception-to-authorization latency distribution?
- [ ] What is the real tolerance window behind error 65 (extemporaneous issue
  date)?
- [ ] What happens on a resend with the same access key of an authorized
  document, of a `NO AUTORIZADO` document, and of a corrected `DEVUELTA`
  document?
- [ ] What does the authorization service return for an unknown access key, and
  for one still being processed? Does error 43 precede 45?
- [ ] Which amount mismatch yields error 52, is there a published rounding
  tolerance behind it, and does the SRI expect IVA rounded per line or on the
  group base? The engine applies the free-invoicer rule (D-21: per-line
  `round2`, group IVA computed independently from the summed bases); the
  owner-run `celcer` session (register item 7) is what confirms it. This stays
  open until that session has been run.
- [ ] Does an environment mismatch between the access key's digit and the
  document's `ambiente` yield error 58?
- [ ] What is the full set of authorization state strings the service returns?

**Certificates and devices**

- [ ] Does a real CA-issued `.p12` load through Android's PKCS12 keystore on
  API 31 and later? With synthetic files, API 31 refuses the modern AES-256
  encoding and opens the legacy one, API 34 and 37 open both, and API 32 and 33
  are unmeasured.

**Delivery and regulation**

- [ ] Which file does the SRI portal hand out as the customer-facing authorized
  XML, and does it match the `<autorizacion>` envelope?
- [ ] Is the supplier-RUC entry (Annex 26 "RUC Proveedor", written on every
  invoice with the issuer's own RUC) accepted in the additional-information
  block? Applicability is settled by the owner's determination above; the
  SRI's behaviour is not observed.
- [ ] What document retention period does the law require? Seven years is
  reported, but the Art. 41 text is unconfirmed.
- [ ] Which IVA code applies to the issuer's services? This is a tax-advice
  question.

**Specification and licensing**

- [ ] Which published revision of `factura_V1.1.0.xsd` is current? The copy
  vendored for the schema gate declares no `ds:Signature` inside `<factura>`;
  another circulating revision does.
- [ ] May the vendored SRI schema be redistributed in this repository?
- [ ] Is the test-scope xades4j dependency, which declares the LGPL with no
  version, compatible with this project's GPLv3?

## 12. Sources

Authoritative, read directly:

- **SRI Ficha Técnica Offline v2.34 (27/07/2026)** — the specification.
- **Resolution NAC-DGERCGC25-00000014** and **NAC-DGERCGC25-00000017** —
  2026 transmission and annulment changes.
- **Resolution NAC-DGERCGC26-00000027** — Annex 26.
- SRI — *Comprobantes electrónicos*: <https://www.sri.gob.ec/facturacion-electronica>

Third-party references used for orientation only, **not** authoritative, and
found to contradict the Ficha on several error codes:

- [Open Factura — access keys](https://www.mintlify.com/miguelangarano/open-factura/concepts/access-keys)
- [Open Factura — SRI endpoints](https://www.mintlify.com/miguelangarano/open-factura/concepts/sri-endpoints)
- [Fonoa — Practical guide to e-invoicing in Ecuador](https://www.fonoa.com/resources/blog/practical-guide-to-e-invoicing-in-ecuador)
