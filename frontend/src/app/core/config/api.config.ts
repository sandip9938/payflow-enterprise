export const API_CONFIG = {
  baseUrl: '',
  openApiDocs: [
    { label: 'Identity & KYC API', port: 8081, url: 'http://localhost:8081/swagger-ui/index.html' },
    { label: 'Wallet & Ledger API', port: 8082, url: 'http://localhost:8082/swagger-ui/index.html' },
    { label: 'Payment, Risk & Audit API', port: 8083, url: 'http://localhost:8083/swagger-ui/index.html' },
    { label: 'Merchant & Webhook API', port: 8084, url: 'http://localhost:8084/swagger-ui/index.html' },
  ],
} as const;
