# InvoiceGuard AI: Akula Siddhartha

## The problem, in my words

Invoice processing involves checking invoice details, identifying incorrect information, detecting duplicate invoices, and deciding whether an invoice can be approved or needs manual review.

The goal of InvoiceGuard AI is to simplify this process by using AI-assisted invoice data extraction and rule-based validation.

The application helps users upload invoices, extract relevant information, review validation results, and track invoice approval statuses.

## Questions I asked (and the answers), and questions I'd still ask

### Questions I asked

- How can invoice information be extracted automatically from uploaded documents?
  - I explored using the Gemini API to assist with invoice data extraction.
- How can incorrect invoice information be identified?
  - I used deterministic validation rules to check extracted invoice information.
- How should duplicate invoices be handled?
  - Duplicate detection should identify potentially repeated invoices for further review.
- How can users handle invoices that fail validation?
  - They should be placed in a review or rejected workflow rather than automatically approved.

### Questions I'd still ask

- What additional invoice validation rules are required for real-world business use?
- Should approval workflows support multiple reviewers?
- What document storage solution should be used for long-term invoice storage?
- What security and access-control requirements are expected for production use?

## Assumptions I made

- Users upload invoices in PDF format.
- AI-assisted extraction provides invoice information for further validation.
- AI extraction results should not be treated as fully verified without validation.
- Deterministic validation rules are used to check invoice information.
- Invoices that require additional verification should be available for human review.
- The application uses a demo identity during development because full authentication is not implemented yet.

## What I built and how to run it

### Features implemented

- Invoice upload interface.
- AI-assisted invoice information extraction using Gemini API.
- Invoice validation using deterministic rules.
- Dashboard for viewing invoice processing information.
- Invoice status categories such as Needs Review, Approved, Duplicates, and Rejected.
- Invoice listing and review interface.
- Backend APIs to support invoice processing.

### Technology stack

**Frontend**
- React
- JavaScript
- Vite
- Axios
- React Router
- Lucide React

**Backend**
- Java 17
- Spring Boot
- Spring Data JPA
- Hibernate
- REST APIs
- Gemini API integration

**Database**
- PostgreSQL
- Neon Database

**Deployment**
- Frontend: Vercel
- Backend: Render
- Database: Neon

### How to run locally

**1. Clone the repository**

```bash
git clone https://github.com/AKULASIDDHARTHA/InvoiceGuard-AI.git
cd InvoiceGuard-AI
```

**2. Run the backend**

```bash
cd backend
```

Configure the required environment variables:

```env
DB_URL=jdbc:postgresql://localhost:5432/invoiceguard_db
DB_USERNAME=postgres
DB_PASSWORD=your_database_password
GEMINI_API_KEY=your_gemini_api_key
JPA_DDL_AUTO=update
```

Run the Spring Boot application using Maven:

```bash
mvn spring-boot:run
```

Backend runs on:

```text
http://localhost:8080
```

**3. Run the frontend**

Open another terminal:

```bash
cd frontend
npm install
```

Create a `.env` file in the frontend folder:

```env
VITE_API_BASE_URL=http://localhost:8080/api
```

Start the frontend:

```bash
npm run dev
```

Frontend runs on:

```text
http://localhost:5173
```

## How I checked it works

- Built and deployed the frontend using Vercel.
- Deployed the Spring Boot backend using Render.
- Configured PostgreSQL using Neon.
- Checked that the deployed frontend opens successfully.
- Configured the frontend API base URL to communicate with the deployed backend.
- Planned invoice upload and extraction checks using sample invoice PDFs.
- Further end-to-end verification of invoice processing and validation is still required.

## How I used AI tools

I used AI tools during development as a coding and learning assistant.

- Used AI assistance to understand implementation approaches and troubleshoot errors.
- Used AI assistance while developing and debugging frontend and backend integration.
- Used AI to understand invoice extraction and validation workflows.
- Reviewed and adapted the generated suggestions to fit the project structure.
- Used AI assistance to understand deployment configuration and resolve deployment issues.

AI was used as a supporting tool. I made the implementation decisions and worked on integrating the components into the application.

## What I'd do next with more time

- Implement complete authentication and role-based access control.
- Improve invoice extraction accuracy for different invoice formats.
- Add more comprehensive invoice validation rules.
- Improve duplicate invoice detection.
- Add permanent cloud storage for uploaded invoice documents.
- Add automated unit and integration tests.
- Improve error handling and logging.
- Implement a complete multi-level invoice approval workflow.

## Demo Video link: https://drive.google.com/file/d/17rQLWH-ZHPHpTD4Coc_QDFFosS2gOD02/view?usp=drivesdk
